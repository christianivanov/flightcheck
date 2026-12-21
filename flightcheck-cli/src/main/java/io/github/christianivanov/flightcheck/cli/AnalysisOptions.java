package io.github.christianivanov.flightcheck.cli;

import io.github.christianivanov.flightcheck.diff.Severity;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import picocli.CommandLine;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;

/** Options that {@code compare} and {@code run} share: how to read the recordings, compare them, and when to fail. */
final class AnalysisOptions {

    /** Lower case on purpose: picocli shows these names in {@code --help} as users type them. */
    enum FailOn {
        none,
        info,
        warning,
        critical;

        Optional<Severity> severity() {
            return this == none ? Optional.empty() : Optional.of(Severity.valueOf(name().toUpperCase(Locale.ROOT)));
        }
    }

    @Option(
            names = "--app-packages",
            paramLabel = "<packages>",
            description =
                    "Comma-separated packages of your application, e.g. com.acme. Default: any class outside the JDK.")
    String appPackages = "";

    @Option(
            names = "--source-roots",
            split = ",",
            paramLabel = "<dirs>",
            description = "Java source roots, relative to the repository. Default: every src/main/java in it.")
    List<Path> sourceRoots = new ArrayList<>();

    @Option(
            names = "--fail-on",
            paramLabel = "<level>",
            defaultValue = "critical",
            description =
                    "Exit with 1 on a regression at or above this level: ${COMPLETION-CANDIDATES} (default: ${DEFAULT-VALUE}).")
    FailOn failOn;

    @Option(
            names = "--alpha",
            paramLabel = "<fdr>",
            defaultValue = "0.05",
            description = "False discovery rate for Benjamini–Hochberg (default: ${DEFAULT-VALUE}).")
    double alpha;

    void validate(CommandLine commandLine) {
        if (alpha <= 0 || alpha >= 1) {
            throw new ParameterException(commandLine, "--alpha must be between 0 and 1");
        }
    }
}
