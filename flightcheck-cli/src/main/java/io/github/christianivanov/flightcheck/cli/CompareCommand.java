package io.github.christianivanov.flightcheck.cli;

import io.github.christianivanov.flightcheck.attrib.Attribution;
import io.github.christianivanov.flightcheck.attrib.Attributor;
import io.github.christianivanov.flightcheck.attrib.UnifiedDiff;
import io.github.christianivanov.flightcheck.core.AppPackages;
import io.github.christianivanov.flightcheck.core.MetricSnapshot;
import io.github.christianivanov.flightcheck.core.SnapshotReader;
import io.github.christianivanov.flightcheck.diff.ComparisonEngine;
import io.github.christianivanov.flightcheck.diff.DiffConfig;
import io.github.christianivanov.flightcheck.diff.RecordingSet;
import io.github.christianivanov.flightcheck.diff.Severity;
import io.github.christianivanov.flightcheck.report.ExitCode;
import io.github.christianivanov.flightcheck.report.JsonReport;
import io.github.christianivanov.flightcheck.report.MarkdownReport;
import io.github.christianivanov.flightcheck.report.ReportContext;
import io.github.christianivanov.flightcheck.report.Verdict;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/** {@code flightcheck compare}: base recordings against head recordings. */
@Command(
        name = "compare",
        mixinStandardHelpOptions = true,
        sortOptions = false,
        description = {
            "Compares base and head recordings, scenario by scenario, and reports what changed.",
            "Each side is a directory of <scenario>/run-<n>.jfr files, as `flightcheck run` and the JUnit extension write them."
        })
final class CompareCommand implements Callable<Integer> {

    enum OutputFormat { markdown, json }

    enum FailOn {
        none, info, warning, critical;

        Optional<Severity> severity() {
            return this == none ? Optional.empty() : Optional.of(Severity.valueOf(name().toUpperCase(java.util.Locale.ROOT)));
        }
    }

    static final String MARKDOWN_FILE = "flightcheck-report.md";
    static final String JSON_FILE = "flightcheck-report.json";

    @Spec
    CommandSpec spec;

    @Option(names = "--base", required = true, paramLabel = "<dir>", description = "Recordings of the base side, e.g. main.")
    Path base;

    @Option(names = "--head", required = true, paramLabel = "<dir>", description = "Recordings of the head side, e.g. the pull request.")
    Path head;

    @Option(names = "--app-packages", paramLabel = "<packages>",
            description = "Comma-separated packages of your application, e.g. com.acme. Default: any class outside the JDK.")
    String appPackages = "";

    @Option(names = "--git-diff", paramLabel = "<file>",
            description = "The pull request's diff (git diff base...head), to relate findings to changed methods.")
    Path gitDiff;

    @Option(names = "--repo", paramLabel = "<dir>", defaultValue = ".",
            description = "Root of the head checkout; paths in the diff are relative to it (default: current directory).")
    Path repo;

    @Option(names = "--source-roots", split = ",", paramLabel = "<dirs>",
            description = "Java source roots relative to --repo. Default: every src/main/java under it.")
    List<Path> sourceRoots = new ArrayList<>();

    @Option(names = "--format", split = ",", paramLabel = "<format>", defaultValue = "markdown",
            description = "markdown, json, or both: markdown,json (default: ${DEFAULT-VALUE}).")
    List<OutputFormat> formats = new ArrayList<>();

    @Option(names = "--output-dir", paramLabel = "<dir>",
            description = "Write " + MARKDOWN_FILE + " and/or " + JSON_FILE + " here instead of printing them.")
    Path outputDir;

    @Option(names = "--fail-on", paramLabel = "<level>", defaultValue = "critical",
            description = "Exit with 1 on a regression at or above this level: ${COMPLETION-CANDIDATES} (default: ${DEFAULT-VALUE}).")
    FailOn failOn;

    @Option(names = "--alpha", paramLabel = "<fdr>", defaultValue = "0.05",
            description = "False discovery rate for Benjamini–Hochberg (default: ${DEFAULT-VALUE}).")
    double alpha;

    @Option(names = "--base-label", paramLabel = "<name>", defaultValue = "base", description = "Name of the base side in the report.")
    String baseLabel;

    @Option(names = "--head-label", paramLabel = "<name>", defaultValue = "head", description = "Name of the head side in the report.")
    String headLabel;

    @Override
    public Integer call() throws Exception {
        for (Path dir : List.of(base, head)) {
            if (!Files.isDirectory(dir)) {
                throw new ParameterException(spec.commandLine(), "Not a directory of recordings: " + dir);
            }
        }
        if (alpha <= 0 || alpha >= 1) {
            throw new ParameterException(spec.commandLine(), "--alpha must be between 0 and 1");
        }

        var reader = new SnapshotReader(AppPackages.parse(appPackages));
        Map<String, List<MetricSnapshot>> baseRuns = RecordingSet.load(base, reader);
        Map<String, List<MetricSnapshot>> headRuns = RecordingSet.load(head, reader);
        if (baseRuns.isEmpty() && headRuns.isEmpty()) {
            throw new ParameterException(spec.commandLine(), "No .jfr recordings under " + base + " or " + head);
        }

        var comparison = new ComparisonEngine(DiffConfig.defaults().withAlpha(alpha)).compare(baseRuns, headRuns);
        Map<String, Attribution> attributions = gitDiff == null ? Map.of() : attribute(comparison);
        var all = new ArrayList<MetricSnapshot>();
        baseRuns.values().forEach(all::addAll);
        headRuns.values().forEach(all::addAll);
        var context = new ReportContext(Main.version(), baseLabel, headLabel, Jvm.mostCommon(all));

        var out = spec.commandLine().getOut();
        var requested = formats.isEmpty() ? EnumSet.of(OutputFormat.markdown) : EnumSet.copyOf(formats);
        if (outputDir != null) {
            Files.createDirectories(outputDir);
            var written = new ArrayList<String>();
            if (requested.contains(OutputFormat.markdown)) {
                written.add(write(outputDir.resolve(MARKDOWN_FILE), MarkdownReport.render(comparison, attributions, context)));
            }
            if (requested.contains(OutputFormat.json)) {
                written.add(write(outputDir.resolve(JSON_FILE), JsonReport.render(comparison, attributions, context)));
            }
            var verdict = Verdict.of(comparison);
            out.printf("%s %s: %d findings in %d scenarios. Report: %s%n", verdict.emoji(), verdict.description(),
                    comparison.findings().size(), comparison.scenarios().size(), String.join(", ", written));
        } else {
            if (requested.contains(OutputFormat.markdown)) {
                out.print(MarkdownReport.render(comparison, attributions, context));
            }
            if (requested.contains(OutputFormat.json)) {
                out.print(JsonReport.render(comparison, attributions, context));
            }
        }
        out.flush();
        return ExitCode.of(comparison, failOn.severity());
    }

    private Map<String, Attribution> attribute(io.github.christianivanov.flightcheck.diff.Comparison comparison)
            throws java.io.IOException {
        if (!Files.isRegularFile(gitDiff)) {
            throw new ParameterException(spec.commandLine(), "No such diff file: " + gitDiff);
        }
        var roots = sourceRoots.isEmpty() ? SourceRoots.discover(repo) : sourceRoots;
        var diff = UnifiedDiff.parse(Files.readString(gitDiff, StandardCharsets.UTF_8));
        return new Attributor(repo, roots, diff).attribute(comparison);
    }

    private static String write(Path file, String content) throws java.io.IOException {
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file.toString();
    }
}
