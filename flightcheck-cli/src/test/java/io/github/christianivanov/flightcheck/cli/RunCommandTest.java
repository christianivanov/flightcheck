package io.github.christianivanov.flightcheck.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import io.github.christianivanov.flightcheck.cli.app.Checkout;
import io.github.christianivanov.flightcheck.report.ExitCode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

/**
 * {@code flightcheck run} on a real git repository with two commits. The project's "build" is a
 * fresh JVM that runs {@link CheckoutTests} with the flightcheck JUnit listener, the way
 * {@code mvn test} would; which version of the code it exercises depends on the checked-out files.
 */
class RunCommandTest {

    private static final String CHECKOUT_SOURCE =
            "src/main/java/io/github/christianivanov/flightcheck/cli/app/Checkout.java";
    private static final String VARIANT_FILE = "variant.txt";
    private static final String TESTS = "RunCommandTest$CheckoutTests.";

    @TempDir
    Path tmp;

    private Path repo;
    private Path results;

    /** A repository whose {@code pr} branch makes {@link Checkout} validate with exceptions. */
    @BeforeEach
    void createRepository() throws Exception {
        repo = Files.createDirectories(tmp.resolve("repo"));
        results = tmp.resolve("results");
        git("init", "--quiet", "--initial-branch=main");

        Path source = repo.resolve(CHECKOUT_SOURCE);
        Files.createDirectories(source.getParent());
        Files.copy(Path.of("src/test/java").resolve(CHECKOUT_SOURCE.substring("src/main/java/".length())), source);
        Files.writeString(repo.resolve(VARIANT_FILE), "main");
        git("add", ".");
        git("commit", "--quiet", "-m", "main");

        git("checkout", "--quiet", "-b", "pr");
        Files.writeString(repo.resolve(VARIANT_FILE), "pull-request");
        String code = Files.readString(source);
        Files.writeString(source, code.replace("Integer.parseInt(code);", "Integer.parseInt(code.strip());"));
        git("commit", "--quiet", "-am", "validate with exceptions");
    }

    @Test
    void recordsBothSidesInterleavedAndFindsTheRegressionInTheChangedMethod() throws Exception {
        var result = run("--runs", "6", "--command", suiteCommand(), "--app-packages", Checkout.class.getPackageName());

        assertThat(result.exitCode()).as(result.out() + result.err()).isEqualTo(ExitCode.REGRESSION);
        assertThat(result.out())
                .contains("flightcheck: pr (")
                .containsSubsequence("base run 1/6", "head run 1/6", "head run 2/6", "base run 2/6", "head run 6/6")
                .contains("❌ critical regressions");

        String report = Files.readString(results.resolve(Analysis.MARKDOWN_FILE));
        assertThat(report)
                .contains("`main` → `pr`")
                .contains("### ❌ `" + TESTS + "validatesCodes`")
                .contains("| high | changed here |")
                .doesNotContain("### ❌ `" + TESTS + "formatsCodes`");
        assertThat(results.resolve(Analysis.JSON_FILE)).exists();
        assertThat(Files.readString(results.resolve(RunCommand.DIFF_FILE))).contains("+pull-request");
        assertThat(results.resolve("logs/head-run-6.log")).exists();
    }

    @Test
    void leavesTheCurrentCheckoutAsItWas() throws Exception {
        run("--runs", "4", "--command", "true");

        assertThat(Files.readString(repo.resolve(VARIANT_FILE))).isEqualTo("pull-request");
        assertThat(git("worktree", "list").lines()).hasSize(1);
        assertThat(git("status", "--porcelain")).isEmpty();
    }

    @Test
    void failingTestsAreAnErrorWithTheEndOfTheLog() throws Exception {
        var result = run("--runs", "4", "--command", "echo the build broke; exit 3");

        assertThat(result.exitCode()).isEqualTo(ExitCode.ERROR);
        assertThat(result.err()).contains("the build broke").contains("The tests failed on base, run 1 (exit code 3)");
    }

    @Test
    void testsThatRecordNothingPointAtTheMissingDependency() throws Exception {
        var result = run("--runs", "4", "--command", "true");

        assertThat(result.exitCode()).isEqualTo(ExitCode.ERROR);
        assertThat(result.err()).contains("recorded nothing on base").contains("flightcheck-junit");
    }

    @Test
    void anUnknownBaseIsAUsageError() throws Exception {
        var result = run("--runs", "4", "--command", "true", "--base", "no-such-branch");

        assertThat(result.exitCode()).isEqualTo(ExitCode.USAGE);
        assertThat(result.err()).contains("Not a commit").contains("no-such-branch");
    }

    @Test
    void tooFewRunsIsAUsageError() throws Exception {
        var result = run("--runs", "3", "--command", "true");

        assertThat(result.exitCode()).isEqualTo(ExitCode.USAGE);
        assertThat(result.err()).contains("--runs must be at least 4");
    }

    // ---------------------------------------------------------------- helpers

    private SnapshotCommandTest.Result run(String... options) {
        var args =
                new ArrayList<>(List.of("run", "--project-dir", repo.toString(), "--output-dir", results.toString()));
        args.addAll(List.of(options));
        return SnapshotCommandTest.run(args.toArray(String[]::new));
    }

    /** Starts {@link SuiteMain} in a fresh JVM with this test's classpath, given in an argument file to spare the shell. */
    private String suiteCommand() throws IOException {
        Path argumentFile = tmp.resolve("java-arguments");
        Files.writeString(
                argumentFile,
                String.join(
                        "\n", "-cp", "\"" + System.getProperty("java.class.path") + "\"", SuiteMain.class.getName()));
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        return "'" + java + "' @'" + argumentFile + "'";
    }

    private String git(String... args) throws Exception {
        var command = new ArrayList<>(List.of(
                "git",
                "-C",
                repo.toString(),
                "-c",
                "user.name=flightcheck",
                "-c",
                "user.email=flightcheck@example.com",
                "-c",
                "commit.gpgsign=false"));
        command.addAll(List.of(args));
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor()).as(output).isZero();
        return output;
    }

    /** The project's test command: runs {@link CheckoutTests} against whichever code is checked out. */
    public static final class SuiteMain {

        public static void main(String[] args) throws IOException {
            CheckoutTests.pullRequest = Files.readString(Path.of(VARIANT_FILE)).equals("pull-request");
            var request = LauncherDiscoveryRequestBuilder.request()
                    .selectors(selectClass(CheckoutTests.class))
                    .build();
            LauncherFactory.create().execute(request);
        }
    }

    /** Tests as a project already has them. */
    static class CheckoutTests {

        static volatile boolean pullRequest;
        static volatile Object sink;

        @Test
        void validatesCodes() {
            for (int i = 0; i < 200; i++) {
                if (pullRequest) {
                    Checkout.validateWithExceptions("ABC");
                } else {
                    Checkout.validateWithCheck("ABC");
                }
            }
        }

        @Test
        void formatsCodes() {
            for (int i = 0; i < 200; i++) {
                sink = "code-" + i;
            }
        }
    }
}
