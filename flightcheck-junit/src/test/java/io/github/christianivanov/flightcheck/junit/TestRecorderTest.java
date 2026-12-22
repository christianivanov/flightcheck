package io.github.christianivanov.flightcheck.junit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import io.github.christianivanov.flightcheck.core.AppPackages;
import io.github.christianivanov.flightcheck.core.FrameKey;
import io.github.christianivanov.flightcheck.core.MetricId;
import io.github.christianivanov.flightcheck.core.MetricSnapshot;
import io.github.christianivanov.flightcheck.core.Normalization;
import io.github.christianivanov.flightcheck.core.SnapshotReader;
import io.github.christianivanov.flightcheck.core.Unmeasured;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

/**
 * Runs an ordinary test class through a real JUnit launcher, as Maven or Gradle would, and checks
 * that the listener JUnit loads by itself records each test separately.
 */
class TestRecorderTest {

    private static final AppPackages APP = AppPackages.parse(TestRecorderTest.class.getPackageName());

    /** How tests of the nested suite are named: by their class's simple binary name. */
    private static final String SUITE = "TestRecorderTest$OrdinaryTests.";

    @TempDir
    Path tmp;

    @Test
    void recordsEveryTestOfAnUnchangedSuiteSeparately() throws IOException {
        var snapshots = runAndRead(Map.of("flightcheck.label", "base"));

        assertThat(snapshots)
                .containsKeys(
                        SUITE + "allocatesFourMebibytes",
                        SUITE + "writesThreeTimes",
                        SUITE + "throwsFiveExceptions",
                        SUITE + "isParameterized[1]",
                        SUITE + "isParameterized[2]");
        assertThat(snapshots.keySet()).noneMatch(test -> test.contains("AScenario"));

        var writes = snapshots.get(SUITE + "writesThreeTimes");
        assertThat(writes.meta().iterations()).isEqualTo(1);
        assertThat(writes.meta().normalization()).isEqualTo(Normalization.PER_ITERATION);
        // The test's own writes; its total also counts class files JUnit reads on first use.
        var writingMethod = new FrameKey(OrdinaryTests.class.getName(), "writesThreeTimes", "(Ljava/nio/file/Path;)V");
        assertThat(writes.frame(MetricId.FILE_OPS, writingMethod)).isEqualTo(3.0);
        assertThat(snapshots.get(SUITE + "allocatesFourMebibytes").global(MetricId.FILE_OPS))
                .hasValue(0.0);
        assertThat(snapshots.get(SUITE + "allocatesFourMebibytes").frames(MetricId.FILE_OPS))
                .isEmpty();
    }

    @Test
    void measuresEachTestsAllocationExactly() throws IOException {
        var snapshots = runAndRead(Map.of("flightcheck.label", "base"));

        double fourMebibytes = 4.0 * 1024 * 1024;
        assertThat(snapshots.get(SUITE + "allocatesFourMebibytes").global(MetricId.ALLOC_BYTES))
                .hasValueSatisfying(bytes -> assertThat(bytes).isCloseTo(fourMebibytes, within(64.0 * 1024)));
        assertThat(snapshots.get(SUITE + "writesThreeTimes").global(MetricId.ALLOC_BYTES))
                .hasValueSatisfying(bytes -> assertThat(bytes).isLessThan(64.0 * 1024));
    }

    @Test
    void doesNotChargeGarbageCollectionsToTheTestTheyLandIn() throws IOException {
        var snapshots = runAndRead(Map.of("flightcheck.label", "base"));

        assertThat(snapshots.values()).allSatisfy(test -> {
            assertThat(test.measures(MetricId.GC_COUNT)).isFalse();
            assertThat(test.measures(MetricId.GC_PAUSE_NANOS)).isFalse();
        });
    }

    @Test
    void comparesExceptionsPerTestOrElseAcrossAllTests() throws IOException {
        var snapshots = runAndRead(Map.of("flightcheck.label", "base"));
        var thrower = snapshots.get(SUITE + "throwsFiveExceptions");
        var throwingMethod = new FrameKey(OrdinaryTests.class.getName(), "throwsFiveExceptions", "()V");

        if (thrower.measures(MetricId.EXCEPTIONS)) {
            // JDK 21: exception events have real timestamps.
            assertThat(thrower.frame(MetricId.EXCEPTIONS, throwingMethod)).isEqualTo(5.0);
            assertThat(snapshots).doesNotContainKey("all tests");
        } else {
            // JDK 25 and later: they cannot be placed in a test, so they are totalled per run.
            assertThat(thrower.meta().unmeasured()).containsEntry(MetricId.EXCEPTIONS, Unmeasured.NOT_PER_TEST);
            var allTests = snapshots.get("all tests");
            assertThat(allTests.meta().normalization()).isEqualTo(Normalization.PER_RUN);
            assertThat(allTests.frame(MetricId.EXCEPTIONS, throwingMethod)).isEqualTo(5.0);
            assertThat(allTests.measures(MetricId.FILE_OPS)).isFalse();
        }
    }

    @Test
    void recordsNothingWithoutASide() throws IOException {
        run(Map.of());

        assertThat(recordings()).isEmpty();
    }

    @Test
    void canBeTurnedOffToRecordOnlyScenarios() throws IOException {
        run(Map.of("flightcheck.label", "base", "flightcheck.tests", "false"));

        assertThat(recordings()).isEmpty();
    }

    // ------------------------------------------------------------------ helpers

    private Map<String, MetricSnapshot> runAndRead(Map<String, String> parameters) throws IOException {
        run(parameters);
        var files = recordings();
        assertThat(files).singleElement().satisfies(file -> {
            assertThat(file.getParent().getParent().getFileName()).hasToString("base");
            assertThat(file.getFileName().toString()).startsWith("run-1-");
        });
        return new SnapshotReader(APP).readAll(files.getFirst(), "unused");
    }

    private void run(Map<String, String> parameters) {
        var request = LauncherDiscoveryRequestBuilder.request()
                .selectors(selectClass(OrdinaryTests.class), selectClass(AScenario.class))
                .configurationParameters(parameters)
                .configurationParameter("flightcheck.outputDir", tmp.toString())
                .build();
        LauncherFactory.create().execute(request);
    }

    /** The listener's recordings, leaving out the scenario's own. */
    private List<Path> recordings() throws IOException {
        try (var files = Files.walk(tmp)) {
            return files.filter(file -> file.toString().endsWith(".jfr"))
                    .filter(file -> file.getParent().getFileName().toString().equals("tests"))
                    .toList();
        }
    }

    /** A test class as a project already has it: no flightcheck annotation anywhere. */
    static class OrdinaryTests {

        static volatile Object sink;

        @Test
        void allocatesFourMebibytes() {
            for (int i = 0; i < 64; i++) {
                sink = new byte[64 * 1024];
            }
        }

        @Test
        void writesThreeTimes(@TempDir Path dir) throws IOException {
            try (var out = new FileOutputStream(dir.resolve("out.bin").toFile())) {
                out.write(1);
                out.write(2);
                out.write(3);
            }
        }

        @Test
        void throwsFiveExceptions() {
            for (int i = 0; i < 5; i++) {
                try {
                    Integer.parseInt("not a number " + i);
                } catch (NumberFormatException e) {
                    sink = e;
                }
            }
        }

        @ParameterizedTest
        @ValueSource(ints = {1, 2})
        void isParameterized(int value) {
            sink = value;
        }
    }

    /** Recorded by its own extension, never by the listener. */
    @FlightcheckScenario(iterations = 1, warmup = 0)
    static class AScenario {

        @ScenarioStep
        void step() {
            OrdinaryTests.sink = new Object();
        }
    }
}
