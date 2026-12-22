package io.github.christianivanov.flightcheck.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.christianivanov.flightcheck.api.Flightcheck;
import io.github.christianivanov.flightcheck.cli.app.Checkout;
import io.github.christianivanov.flightcheck.report.ExitCode;
import java.nio.file.Files;
import java.nio.file.Path;
import jdk.jfr.Recording;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Real recordings in, report and exit code out. */
class CompareCommandTest {

    private static final String SCENARIO = "CheckoutScenario.validate";
    private static final String APP = Checkout.class.getPackageName();

    /**
     * Runs per side. Four is the minimum flightcheck accepts, but then the smallest possible
     * p-value is 2/70 ≈ 0.029: one or two noisy candidates in the Benjamini–Hochberg family (CPU
     * samples on a busy CI runner, say) push a clear regression above α. Six runs give 2/924.
     */
    private static final int RUNS = 6;

    @TempDir
    Path tmp;

    @Test
    void aPullRequestThatThrowsExceptionsFailsTheBuild() throws Exception {
        record("base", RUNS, () -> Checkout.validateWithCheck("ABC"));
        record("head", RUNS, () -> Checkout.validateWithExceptions("ABC"));

        var result = SnapshotCommandTest.run(
                "compare",
                "--base",
                tmp.resolve("base").toString(),
                "--head",
                tmp.resolve("head").toString(),
                "--app-packages",
                APP,
                "--base-label",
                "main",
                "--head-label",
                "PR #7");

        assertThat(result.exitCode()).as(result.out()).isEqualTo(ExitCode.REGRESSION);
        assertThat(result.out())
                .contains("## ❌ flightcheck")
                .contains("### ❌ `" + SCENARIO + "`")
                .contains("`Checkout.validateWithExceptions`")
                .contains("| Exceptions | 0 → 3 | **new** | 🔴 critical | high |")
                .contains("main → PR #7");
    }

    @Test
    void relatesTheRegressionToTheMethodThePullRequestChanged() throws Exception {
        record("base", RUNS, () -> Checkout.validateWithCheck("ABC"));
        record("head", RUNS, () -> Checkout.validateWithExceptions("ABC"));
        // A checkout whose diff touches validateWithExceptions.
        Path repo = tmp.resolve("repo");
        Path source = repo.resolve("app/src/main/java/io/github/christianivanov/flightcheck/cli/app/Checkout.java");
        Files.createDirectories(source.getParent());
        Files.copy(Path.of("src/test/java/io/github/christianivanov/flightcheck/cli/app/Checkout.java"), source);
        int line = lineOf(source, "public static void validateWithExceptions");
        Path diff = tmp.resolve("pr.diff");
        Files.writeString(
                diff, """
                diff --git a/app/src/main/java/io/github/christianivanov/flightcheck/cli/app/Checkout.java b/app/src/main/java/io/github/christianivanov/flightcheck/cli/app/Checkout.java
                --- a/app/src/main/java/io/github/christianivanov/flightcheck/cli/app/Checkout.java
                +++ b/app/src/main/java/io/github/christianivanov/flightcheck/cli/app/Checkout.java
                @@ -%d,1 +%d,2 @@
                 %s
                +        for (int i = 0; i < 3; i++) {
                """.formatted(line, line, Files.readAllLines(source).get(line - 1)));

        var result = SnapshotCommandTest.run(
                "compare",
                "--base",
                tmp.resolve("base").toString(),
                "--head",
                tmp.resolve("head").toString(),
                "--app-packages",
                APP,
                "--git-diff",
                diff.toString(),
                "--repo",
                repo.toString());

        assertThat(result.exitCode()).as(result.out()).isEqualTo(ExitCode.REGRESSION);
        assertThat(result.out())
                .contains("| Confidence | Attribution |")
                .contains("| high | changed here |")
                .contains("```diff");
    }

    private static int lineOf(Path file, String text) throws java.io.IOException {
        var lines = Files.readAllLines(file);
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(text)) {
                return i + 1;
            }
        }
        throw new AssertionError(text + " not in " + file);
    }

    @Test
    void identicalCodeOnBothSidesPasses() throws Exception {
        record("base", RUNS, () -> Checkout.validateWithCheck("ABC"));
        record("head", RUNS, () -> Checkout.validateWithCheck("ABC"));

        var result = SnapshotCommandTest.run(
                "compare",
                "--base",
                tmp.resolve("base").toString(),
                "--head",
                tmp.resolve("head").toString(),
                "--app-packages",
                APP,
                "--fail-on",
                "info");

        assertThat(result.exitCode()).as(result.out()).isEqualTo(ExitCode.OK);
        assertThat(result.out()).contains("## ✅ flightcheck · no regressions");
    }

    @Test
    void writesReportFilesAndCanBeToldNotToFail() throws Exception {
        record("base", RUNS, () -> Checkout.validateWithCheck("ABC"));
        record("head", RUNS, () -> Checkout.validateWithExceptions("ABC"));
        Path out = tmp.resolve("report");

        var result = SnapshotCommandTest.run(
                "compare",
                "--base",
                tmp.resolve("base").toString(),
                "--head",
                tmp.resolve("head").toString(),
                "--app-packages",
                APP,
                "--format",
                "markdown,json",
                "--output-dir",
                out.toString(),
                "--fail-on",
                "none");

        assertThat(result.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(result.out()).startsWith("❌ critical regressions:");
        assertThat(Files.readString(out.resolve(Analysis.MARKDOWN_FILE))).startsWith("<!-- flightcheck-report -->");
        assertThat(Files.readString(out.resolve(Analysis.JSON_FILE))).contains("\"verdict\": \"FAIL\"");
    }

    @Test
    void anLlmThatFailsCostsTheReportItsExplanationsOnly() throws Exception {
        record("base", RUNS, () -> Checkout.validateWithCheck("ABC"));
        record("head", RUNS, () -> Checkout.validateWithExceptions("ABC"));

        // Fails whether or not an Ollama is running here: nobody has a model with this name.
        var result = SnapshotCommandTest.run(
                "compare",
                "--base",
                tmp.resolve("base").toString(),
                "--head",
                tmp.resolve("head").toString(),
                "--app-packages",
                APP,
                "--explain",
                "ollama",
                "--explain-model",
                "flightcheck-no-such-model");

        assertThat(result.exitCode()).as(result.out()).isEqualTo(ExitCode.REGRESSION);
        assertThat(result.out()).contains("## ❌ flightcheck").doesNotContain("Likely causes");
        assertThat(result.err()).contains("warning: the report has no explanations");
    }

    @Test
    void anIncompleteLlmConfigurationIsAUsageError() throws Exception {
        Files.createDirectories(tmp.resolve("base"));
        Files.createDirectories(tmp.resolve("head"));

        var result = SnapshotCommandTest.run(
                "compare",
                "--base",
                tmp.resolve("base").toString(),
                "--head",
                tmp.resolve("head").toString(),
                "--explain",
                "ollama");

        assertThat(result.exitCode()).isEqualTo(ExitCode.USAGE);
        assertThat(result.err()).contains("--explain ollama needs --explain-model");
    }

    @Test
    void tooFewRunsExitsWithInsufficientData() throws Exception {
        record("base", 3, () -> Checkout.validateWithCheck("ABC"));
        record("head", 3, () -> Checkout.validateWithExceptions("ABC"));

        var result = SnapshotCommandTest.run(
                "compare",
                "--base",
                tmp.resolve("base").toString(),
                "--head",
                tmp.resolve("head").toString());

        assertThat(result.exitCode()).isEqualTo(ExitCode.INSUFFICIENT_DATA);
        assertThat(result.out()).contains("Not compared: too few runs.");
    }

    @Test
    void missingDirectoriesAreAUsageError() {
        var result = SnapshotCommandTest.run(
                "compare",
                "--base",
                tmp.resolve("nope").toString(),
                "--head",
                tmp.resolve("nope").toString());

        assertThat(result.exitCode()).isEqualTo(ExitCode.USAGE);
        assertThat(result.err()).contains("Not a directory of recordings");
    }

    @Test
    void anUnreadableRecordingIsAnErrorNotARegression() throws Exception {
        Files.createDirectories(tmp.resolve("base/S.s"));
        Files.createDirectories(tmp.resolve("head/S.s"));
        Files.writeString(tmp.resolve("base/S.s/run-1.jfr"), "not a recording");
        Files.writeString(tmp.resolve("head/S.s/run-1.jfr"), "not a recording");

        var result = SnapshotCommandTest.run(
                "compare",
                "--base",
                tmp.resolve("base").toString(),
                "--head",
                tmp.resolve("head").toString());

        assertThat(result.exitCode()).isEqualTo(ExitCode.ERROR);
        assertThat(result.err()).contains("run-1.jfr");
    }

    private void record(String side, int runs, Runnable step) throws Exception {
        for (int run = 1; run <= runs; run++) {
            Path file = tmp.resolve(side).resolve(SCENARIO).resolve("run-" + run + ".jfr");
            Files.createDirectories(file.getParent());
            try (var recording = new Recording(Flightcheck.configuration())) {
                recording.start();
                for (int i = 0; i < 200; i++) {
                    try (var it = Flightcheck.iteration(SCENARIO)) {
                        step.run();
                    }
                }
                recording.stop();
                recording.dump(file);
            }
        }
    }
}
