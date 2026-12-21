package io.github.christianivanov.flightcheck.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import io.github.christianivanov.flightcheck.cli.app.Checkout;
import io.github.christianivanov.flightcheck.report.ExitCode;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

/**
 * The whole path for a project that changes nothing in its tests: run the suite a few times on
 * each side with the JUnit listener recording, then compare.
 */
class CompareExistingTestsTest {

    private static final int RUNS = 6;
    private static final String SUITE = "CompareExistingTestsTest$CheckoutTests.";

    @TempDir
    Path tmp;

    @Test
    void findsTheTestWhoseCodeThePullRequestMadeWorse() {
        recordSuite("base", false);
        recordSuite("head", true);

        var result = SnapshotCommandTest.run(
                "compare",
                "--base",
                tmp.resolve("base").toString(),
                "--head",
                tmp.resolve("head").toString(),
                "--app-packages",
                Checkout.class.getPackageName());

        assertThat(result.exitCode()).as(result.out()).isEqualTo(ExitCode.REGRESSION);
        assertThat(result.out())
                .contains("### ❌ `" + SUITE + "validatesCodes`")
                .contains("| Allocated |")
                .doesNotContain("### ❌ `" + SUITE + "formatsCodes`");
    }

    private void recordSuite(String side, boolean pullRequest) {
        CheckoutTests.pullRequest = pullRequest;
        for (int run = 1; run <= RUNS; run++) {
            var request = LauncherDiscoveryRequestBuilder.request()
                    .selectors(selectClass(CheckoutTests.class))
                    .configurationParameter("flightcheck.label", side)
                    .configurationParameter("flightcheck.run", String.valueOf(run))
                    .configurationParameter("flightcheck.outputDir", tmp.toString())
                    .build();
            LauncherFactory.create().execute(request);
        }
    }

    /** Tests as a project already has them; the pull request changes the code one of them covers. */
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
