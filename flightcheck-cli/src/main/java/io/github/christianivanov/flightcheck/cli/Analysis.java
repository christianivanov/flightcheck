package io.github.christianivanov.flightcheck.cli;

import io.github.christianivanov.flightcheck.attrib.Attribution;
import io.github.christianivanov.flightcheck.attrib.Attributor;
import io.github.christianivanov.flightcheck.attrib.UnifiedDiff;
import io.github.christianivanov.flightcheck.core.AppPackages;
import io.github.christianivanov.flightcheck.core.MetricSnapshot;
import io.github.christianivanov.flightcheck.core.SnapshotReader;
import io.github.christianivanov.flightcheck.diff.Comparison;
import io.github.christianivanov.flightcheck.diff.ComparisonEngine;
import io.github.christianivanov.flightcheck.diff.DiffConfig;
import io.github.christianivanov.flightcheck.diff.RecordingSet;
import io.github.christianivanov.flightcheck.report.ExitCode;
import io.github.christianivanov.flightcheck.report.JsonReport;
import io.github.christianivanov.flightcheck.report.MarkdownReport;
import io.github.christianivanov.flightcheck.report.ReportContext;
import io.github.christianivanov.flightcheck.report.Verdict;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * What {@code compare} and {@code run} do once both sides are recorded: compare them, relate the
 * findings to the pull request's changes, and render the reports.
 */
final class Analysis {

    /** Lower case on purpose: picocli shows these names in {@code --help} as users type them. */
    enum OutputFormat {
        markdown,
        json
    }

    static final String MARKDOWN_FILE = "flightcheck-report.md";
    static final String JSON_FILE = "flightcheck-report.json";

    /**
     * The pull request's changes, to relate findings to.
     *
     * @param unifiedDiff the output of {@code git diff base...head}
     * @param repo        root of the head checkout; paths in the diff are relative to it
     * @param sourceRoots Java source roots relative to {@code repo}; empty to find them
     */
    record Changes(String unifiedDiff, Path repo, List<Path> sourceRoots) {}

    private final Comparison comparison;
    private final Map<String, Attribution> attributions;
    private final ReportContext context;

    private Analysis(Comparison comparison, Map<String, Attribution> attributions, ReportContext context) {
        this.comparison = comparison;
        this.attributions = attributions;
        this.context = context;
    }

    static Analysis of(
            Path baseDir,
            Path headDir,
            AnalysisOptions options,
            Optional<Changes> changes,
            String baseLabel,
            String headLabel)
            throws IOException {
        var reader = new SnapshotReader(AppPackages.parse(options.appPackages));
        Map<String, List<MetricSnapshot>> baseRuns = RecordingSet.load(baseDir, reader);
        Map<String, List<MetricSnapshot>> headRuns = RecordingSet.load(headDir, reader);

        var comparison =
                new ComparisonEngine(DiffConfig.defaults().withAlpha(options.alpha)).compare(baseRuns, headRuns);
        Map<String, Attribution> attributions = changes.isPresent() ? attribute(comparison, changes.get()) : Map.of();
        var jvm = Jvm.mostCommon(allRuns(baseRuns, headRuns));
        return new Analysis(comparison, attributions, new ReportContext(Main.version(), baseLabel, headLabel, jvm));
    }

    private static Map<String, Attribution> attribute(Comparison comparison, Changes changes) throws IOException {
        var roots = changes.sourceRoots().isEmpty() ? SourceRoots.discover(changes.repo()) : changes.sourceRoots();
        var diff = UnifiedDiff.parse(changes.unifiedDiff());
        return new Attributor(changes.repo(), roots, diff).attribute(comparison);
    }

    private static List<MetricSnapshot> allRuns(
            Map<String, List<MetricSnapshot>> base, Map<String, List<MetricSnapshot>> head) {
        return Stream.of(base, head)
                .flatMap(side -> side.values().stream())
                .flatMap(List::stream)
                .toList();
    }

    /** Whether either side had any recording at all. */
    boolean foundRecordings() {
        return !comparison.scenarios().isEmpty();
    }

    int exitCode(AnalysisOptions.FailOn failOn) {
        return ExitCode.of(comparison, failOn.severity());
    }

    String markdown() {
        return MarkdownReport.render(comparison, attributions, context);
    }

    String json() {
        return JsonReport.render(comparison, attributions, context);
    }

    /** Writes the requested reports to {@code outputDir}, returning the files written. */
    List<Path> write(Path outputDir, Set<OutputFormat> formats) throws IOException {
        Files.createDirectories(outputDir);
        var written = new ArrayList<Path>();
        if (formats.contains(OutputFormat.markdown)) {
            written.add(Files.writeString(outputDir.resolve(MARKDOWN_FILE), markdown(), StandardCharsets.UTF_8));
        }
        if (formats.contains(OutputFormat.json)) {
            written.add(Files.writeString(outputDir.resolve(JSON_FILE), json(), StandardCharsets.UTF_8));
        }
        return written;
    }

    /** One line for a terminal: {@code ❌ critical regressions: 2 findings in 14 scenarios.} */
    String summary() {
        var verdict = Verdict.of(comparison);
        return "%s %s: %d findings in %d scenarios."
                .formatted(
                        verdict.emoji(),
                        verdict.description(),
                        comparison.findings().size(),
                        comparison.scenarios().size());
    }
}
