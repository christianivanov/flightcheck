package io.github.christianivanov.flightcheck.cli;

import io.github.christianivanov.flightcheck.cli.Analysis.OutputFormat;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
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

    @Spec
    CommandSpec spec;

    @Option(
            names = "--base",
            required = true,
            paramLabel = "<dir>",
            description = "Recordings of the base side, e.g. main.")
    Path base;

    @Option(
            names = "--head",
            required = true,
            paramLabel = "<dir>",
            description = "Recordings of the head side, e.g. the pull request.")
    Path head;

    @Option(
            names = "--git-diff",
            paramLabel = "<file>",
            description = "The pull request's diff (git diff base...head), to relate findings to changed methods.")
    Path gitDiff;

    @Option(
            names = "--repo",
            paramLabel = "<dir>",
            defaultValue = ".",
            description =
                    "Root of the head checkout; paths in the diff are relative to it (default: current directory).")
    Path repo;

    @Mixin
    AnalysisOptions options;

    @Option(
            names = "--format",
            split = ",",
            paramLabel = "<format>",
            defaultValue = "markdown",
            description = "markdown, json, or both: markdown,json (default: ${DEFAULT-VALUE}).")
    List<OutputFormat> formats = new ArrayList<>();

    @Option(
            names = "--output-dir",
            paramLabel = "<dir>",
            description = "Write " + Analysis.MARKDOWN_FILE + " and/or " + Analysis.JSON_FILE
                    + " here instead of printing them.")
    Path outputDir;

    @Option(
            names = "--base-label",
            paramLabel = "<name>",
            defaultValue = "base",
            description = "Name of the base side in the report.")
    String baseLabel;

    @Option(
            names = "--head-label",
            paramLabel = "<name>",
            defaultValue = "head",
            description = "Name of the head side in the report.")
    String headLabel;

    @Override
    public Integer call() throws IOException {
        validateOptions();

        var analysis = Analysis.of(base, head, options, changes(), baseLabel, headLabel);
        if (!analysis.foundRecordings()) {
            throw usageError("No .jfr recordings under " + base + " or " + head);
        }
        analysis = analysis.explainedBy(options.explainer(), spec.commandLine().getErr());

        if (outputDir == null) {
            printReports(analysis);
        } else {
            var written = analysis.write(outputDir, requestedFormats());
            var out = spec.commandLine().getOut();
            out.println(analysis.summary() + " Report: "
                    + written.stream().map(Path::toString).collect(Collectors.joining(", ")));
            out.flush();
        }
        return analysis.exitCode(options.failOn);
    }

    private void validateOptions() {
        for (Path dir : List.of(base, head)) {
            if (!Files.isDirectory(dir)) {
                throw usageError("Not a directory of recordings: " + dir);
            }
        }
        options.validate(spec.commandLine());
        if (gitDiff != null && !Files.isRegularFile(gitDiff)) {
            throw usageError("No such diff file: " + gitDiff);
        }
    }

    private Optional<Analysis.Changes> changes() throws IOException {
        if (gitDiff == null) {
            return Optional.empty();
        }
        var diff = Files.readString(gitDiff, StandardCharsets.UTF_8);
        return Optional.of(new Analysis.Changes(diff, repo, options.sourceRoots));
    }

    private Set<OutputFormat> requestedFormats() {
        return formats.isEmpty() ? EnumSet.of(OutputFormat.markdown) : EnumSet.copyOf(formats);
    }

    private void printReports(Analysis analysis) {
        var out = spec.commandLine().getOut();
        var requested = requestedFormats();
        if (requested.contains(OutputFormat.markdown)) {
            out.print(analysis.markdown());
        }
        if (requested.contains(OutputFormat.json)) {
            out.print(analysis.json());
        }
        out.flush();
    }

    private ParameterException usageError(String message) {
        return new ParameterException(spec.commandLine(), message);
    }
}
