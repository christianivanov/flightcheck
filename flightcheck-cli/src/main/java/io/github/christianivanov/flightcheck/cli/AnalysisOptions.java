package io.github.christianivanov.flightcheck.cli;

import io.github.christianivanov.flightcheck.diff.Severity;
import io.github.christianivanov.flightcheck.explain.Explainer;
import io.github.christianivanov.flightcheck.explain.Provider;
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

    @Option(
            names = "--explain",
            paramLabel = "<provider>",
            description = "Ask an LLM for the likely causes and fixes: ${COMPLETION-CANDIDATES}. Sends it the findings "
                    + "and the pull request's diff. Never changes the verdict. The key comes from "
                    + "ANTHROPIC_API_KEY or OPENAI_API_KEY. Default: no LLM.")
    Provider explainWith;

    @Option(
            names = "--explain-model",
            paramLabel = "<model>",
            description = "Model to ask. Optional with anthropic, required with openai and ollama.")
    String explainModel;

    /** Checks the options before any recording starts, so that a typo does not cost a whole run. */
    void validate(CommandLine commandLine) {
        if (alpha <= 0 || alpha >= 1) {
            throw new ParameterException(commandLine, "--alpha must be between 0 and 1");
        }
        if (explainModel != null && explainWith == null) {
            throw new ParameterException(commandLine, "--explain-model needs --explain");
        }
        try {
            explainer();
        } catch (IllegalArgumentException e) {
            throw new ParameterException(commandLine, e.getMessage());
        }
    }

    /** What asks the LLM, if the user wants one. */
    Optional<Explainer> explainer() {
        return Optional.ofNullable(explainWith)
                .map(provider -> provider.explainer(Optional.ofNullable(explainModel), System::getenv));
    }
}
