package io.github.christianivanov.flightcheck.junit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;
import static org.junit.platform.testkit.engine.EventConditions.event;
import static org.junit.platform.testkit.engine.EventConditions.finishedWithFailure;
import static org.junit.platform.testkit.engine.EventConditions.test;
import static org.junit.platform.testkit.engine.TestExecutionResultConditions.instanceOf;
import static org.junit.platform.testkit.engine.TestExecutionResultConditions.message;

import io.github.christianivanov.flightcheck.api.Flightcheck;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import jdk.jfr.Event;
import jdk.jfr.Name;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionConfigurationException;
import org.junit.jupiter.api.io.TempDir;
import org.junit.platform.testkit.engine.EngineExecutionResults;
import org.junit.platform.testkit.engine.EngineTestKit;

class FlightcheckExtensionTest {

    @TempDir
    Path out;

    /** Emitted by the fixture steps, so a recording shows which calls happened while it ran. */
    @Name("flightcheck.test.StepCalled")
    static final class StepCalled extends Event {}

    // ------------------------------------------------------------------ fixtures

    @FlightcheckScenario(warmup = 7, iterations = 25)
    static class CountingScenario {
        static final AtomicInteger calls = new AtomicInteger();

        @ScenarioStep
        void step() {
            calls.incrementAndGet();
            new StepCalled().commit();
        }
    }

    @FlightcheckScenario(warmup = 10, iterations = 400, threads = 4)
    static class ConcurrentScenario {
        static final AtomicInteger calls = new AtomicInteger();
        static final Set<String> threads = java.util.concurrent.ConcurrentHashMap.newKeySet();

        @ScenarioStep
        void step() throws InterruptedException {
            calls.incrementAndGet();
            threads.add(Thread.currentThread().getName());
            // Long enough that one thread cannot run every iteration before the others start,
            // even on a two-core CI runner.
            Thread.sleep(1);
        }
    }

    @FlightcheckScenario(warmup = 0, iterations = 50, virtualThreads = true, threads = 8)
    static class VirtualThreadScenario {
        static final AtomicInteger virtualCalls = new AtomicInteger();

        @ScenarioStep
        void step() {
            if (Thread.currentThread().isVirtual()) {
                virtualCalls.incrementAndGet();
            }
        }
    }

    @FlightcheckScenario(warmup = 0, iterations = 10)
    static class FailingScenario {
        static final AtomicInteger calls = new AtomicInteger();

        @ScenarioStep
        void step() {
            if (calls.incrementAndGet() == 3) {
                throw new IllegalStateException("boom on purpose");
            }
        }
    }

    @FlightcheckScenario(warmup = 1, iterations = 3)
    static class TwoStepsAndATestScenario {
        static final AtomicInteger plainTestCalls = new AtomicInteger();
        static final AtomicInteger beforeEachCalls = new AtomicInteger();

        @BeforeEach
        void setUp() {
            beforeEachCalls.incrementAndGet();
        }

        @ScenarioStep
        void first() {}

        @ScenarioStep
        void second() {}

        @Test
        void plainTest() {
            plainTestCalls.incrementAndGet();
        }
    }

    @FlightcheckScenario(iterations = 0)
    static class InvalidScenario {
        @ScenarioStep
        void step() {}
    }

    // ------------------------------------------------------------------ tests

    @Test
    void runsWarmupUnrecordedThenRecordsExactlyTheIterations() throws Exception {
        CountingScenario.calls.set(0);

        run(CountingScenario.class, "base", 3)
                .testEvents()
                .assertStatistics(s -> s.succeeded(1).failed(0));

        assertThat(CountingScenario.calls).hasValue(7 + 25);
        var file = out.resolve("base/CountingScenario.step/run-3.jfr");
        assertThat(file).exists();
        var events = RecordingFile.readAllEvents(file);
        assertThat(count(events, "flightcheck.test.StepCalled"))
                .as("step calls inside the recording")
                .isEqualTo(25);
        assertThat(count(events, Flightcheck.ITERATION_EVENT)).isEqualTo(25);
        assertThat(events.stream()
                        .filter(e -> e.getEventType().getName().equals(Flightcheck.ITERATION_EVENT))
                        .map(e -> e.getString("scenario"))
                        .distinct())
                .containsExactly("CountingScenario.step");
    }

    @Test
    void sharesTheIterationsAcrossThreads() throws Exception {
        ConcurrentScenario.calls.set(0);
        ConcurrentScenario.threads.clear();

        run(ConcurrentScenario.class, "head", 1).testEvents().assertStatistics(s -> s.succeeded(1));

        assertThat(ConcurrentScenario.calls).hasValue(10 + 400);
        assertThat(ConcurrentScenario.threads).hasSizeGreaterThan(1);
        var events = RecordingFile.readAllEvents(out.resolve("head/ConcurrentScenario.step/run-1.jfr"));
        assertThat(count(events, Flightcheck.ITERATION_EVENT)).isEqualTo(400);
        Set<Long> recordedThreads = new HashSet<>();
        events.stream()
                .filter(e -> e.getEventType().getName().equals(Flightcheck.ITERATION_EVENT))
                .forEach(e -> recordedThreads.add(e.getThread().getJavaThreadId()));
        assertThat(recordedThreads).hasSizeGreaterThan(1);
    }

    @Test
    void canRunOnVirtualThreads() {
        VirtualThreadScenario.virtualCalls.set(0);

        run(VirtualThreadScenario.class, "base", 1).testEvents().assertStatistics(s -> s.succeeded(1));

        assertThat(VirtualThreadScenario.virtualCalls).hasValue(50);
    }

    @Test
    void aFailingStepFailsTheTestAndWritesNoRecording() {
        FailingScenario.calls.set(0);

        run(FailingScenario.class, "base", 1)
                .testEvents()
                .assertThatEvents()
                .haveExactly(
                        1,
                        event(
                                test("step"),
                                finishedWithFailure(
                                        instanceOf(IllegalStateException.class), message("boom on purpose"))));

        assertThat(out.resolve("base/FailingScenario.step/run-1.jfr")).doesNotExist();
    }

    @Test
    void eachStepIsItsOwnScenarioAndPlainTestsRunNormally() {
        TwoStepsAndATestScenario.plainTestCalls.set(0);
        TwoStepsAndATestScenario.beforeEachCalls.set(0);

        run(TwoStepsAndATestScenario.class, "base", 1).testEvents().assertStatistics(s -> s.succeeded(3));

        assertThat(out.resolve("base/TwoStepsAndATestScenario.first/run-1.jfr")).exists();
        assertThat(out.resolve("base/TwoStepsAndATestScenario.second/run-1.jfr"))
                .exists();
        assertThat(TwoStepsAndATestScenario.plainTestCalls).hasValue(1);
        assertThat(TwoStepsAndATestScenario.beforeEachCalls)
                .as("once per test, not per iteration")
                .hasValue(3);
    }

    @Test
    void withoutALabelFailsWithAClearMessage() throws Exception {
        CountingScenario.calls.set(0);

        var results = EngineTestKit.engine("junit-jupiter")
                .selectors(selectClass(CountingScenario.class))
                .configurationParameter(RunSettings.OUTPUT_DIR_PARAMETER, out.toString())
                .execute();

        results.testEvents()
                .assertThatEvents()
                .haveExactly(
                        1,
                        event(
                                test("step"),
                                finishedWithFailure(
                                        instanceOf(ExtensionConfigurationException.class),
                                        message(m -> m.contains("FLIGHTCHECK_LABEL")))));
        assertThat(CountingScenario.calls).as("nothing runs without a label").hasValue(0);
        try (var files = Files.list(out)) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    void rejectsInvalidAttributes() {
        run(InvalidScenario.class, "base", 1)
                .testEvents()
                .assertThatEvents()
                .haveExactly(
                        1,
                        event(
                                test("step"),
                                finishedWithFailure(
                                        instanceOf(ExtensionConfigurationException.class),
                                        message(m -> m.contains("iterations")))));
    }

    @Test
    void scenariosCarryTheFlightcheckTag() {
        var results = EngineTestKit.engine("junit-jupiter")
                .selectors(selectClass(CountingScenario.class))
                .filters(org.junit.platform.launcher.TagFilter.excludeTags(FlightcheckScenario.TAG))
                .execute();

        results.testEvents().assertStatistics(s -> s.started(0));
    }

    // ------------------------------------------------------------------ helpers

    private EngineExecutionResults run(Class<?> scenario, String label, int runNumber) {
        return EngineTestKit.engine("junit-jupiter")
                .selectors(selectClass(scenario))
                .configurationParameter(RunSettings.LABEL_PARAMETER, label)
                .configurationParameter(RunSettings.RUN_PARAMETER, Integer.toString(runNumber))
                .configurationParameter(RunSettings.OUTPUT_DIR_PARAMETER, out.toString())
                .execute();
    }

    private static long count(List<RecordedEvent> events, String name) {
        return events.stream()
                .filter(e -> e.getEventType().getName().equals(name))
                .count();
    }
}
