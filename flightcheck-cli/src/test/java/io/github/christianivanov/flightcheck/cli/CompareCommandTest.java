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

    @TempDir
    Path tmp;

    @Test
    void aPullRequestThatThrowsExceptionsFailsTheBuild() throws Exception {
        record("base", 4, () -> Checkout.validateWithCheck("ABC"));
        record("head", 4, () -> Checkout.validateWithExceptions("ABC"));

        var result = SnapshotCommandTest.run("compare", "--base", tmp.resolve("base").toString(),
                "--head", tmp.resolve("head").toString(), "--app-packages", APP,
                "--base-label", "main", "--head-label", "PR #7");

        assertThat(result.exitCode()).isEqualTo(ExitCode.REGRESSION);
        assertThat(result.out())
                .contains("## ❌ flightcheck")
                .contains("### ❌ `" + SCENARIO + "`")
                .contains("`Checkout.validateWithExceptions`")
                .contains("| Exceptions | 0 → 3 | **new** | 🔴 critical | high |")
                .contains("main → PR #7");
    }

    @Test
    void identicalCodeOnBothSidesPasses() throws Exception {
        record("base", 4, () -> Checkout.validateWithCheck("ABC"));
        record("head", 4, () -> Checkout.validateWithCheck("ABC"));

        var result = SnapshotCommandTest.run("compare", "--base", tmp.resolve("base").toString(),
                "--head", tmp.resolve("head").toString(), "--app-packages", APP, "--fail-on", "info");

        assertThat(result.exitCode()).as(result.out()).isEqualTo(ExitCode.OK);
        assertThat(result.out()).contains("## ✅ flightcheck · no regressions");
    }

    @Test
    void writesReportFilesAndCanBeToldNotToFail() throws Exception {
        record("base", 4, () -> Checkout.validateWithCheck("ABC"));
        record("head", 4, () -> Checkout.validateWithExceptions("ABC"));
        Path out = tmp.resolve("report");

        var result = SnapshotCommandTest.run("compare", "--base", tmp.resolve("base").toString(),
                "--head", tmp.resolve("head").toString(), "--app-packages", APP,
                "--format", "markdown,json", "--output-dir", out.toString(), "--fail-on", "none");

        assertThat(result.exitCode()).isEqualTo(ExitCode.OK);
        assertThat(result.out()).startsWith("❌ critical regressions:");
        assertThat(Files.readString(out.resolve(CompareCommand.MARKDOWN_FILE))).startsWith("<!-- flightcheck-report -->");
        assertThat(Files.readString(out.resolve(CompareCommand.JSON_FILE))).contains("\"verdict\": \"FAIL\"");
    }

    @Test
    void tooFewRunsExitsWithInsufficientData() throws Exception {
        record("base", 3, () -> Checkout.validateWithCheck("ABC"));
        record("head", 3, () -> Checkout.validateWithExceptions("ABC"));

        var result = SnapshotCommandTest.run("compare", "--base", tmp.resolve("base").toString(),
                "--head", tmp.resolve("head").toString());

        assertThat(result.exitCode()).isEqualTo(ExitCode.INSUFFICIENT_DATA);
        assertThat(result.out()).contains("Not compared: too few runs.");
    }

    @Test
    void missingDirectoriesAreAUsageError() {
        var result = SnapshotCommandTest.run("compare", "--base", tmp.resolve("nope").toString(),
                "--head", tmp.resolve("nope").toString());

        assertThat(result.exitCode()).isEqualTo(ExitCode.USAGE);
        assertThat(result.err()).contains("Not a directory of recordings");
    }

    @Test
    void anUnreadableRecordingIsAnErrorNotARegression() throws Exception {
        Files.createDirectories(tmp.resolve("base/S.s"));
        Files.createDirectories(tmp.resolve("head/S.s"));
        Files.writeString(tmp.resolve("base/S.s/run-1.jfr"), "not a recording");
        Files.writeString(tmp.resolve("head/S.s/run-1.jfr"), "not a recording");

        var result = SnapshotCommandTest.run("compare", "--base", tmp.resolve("base").toString(),
                "--head", tmp.resolve("head").toString());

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
