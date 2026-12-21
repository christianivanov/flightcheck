package io.github.christianivanov.flightcheck.junit;

import io.github.christianivanov.flightcheck.api.Flightcheck;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import jdk.jfr.Recording;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.TestTag;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;

/**
 * Records a project's existing tests with JFR, with no change to them.
 *
 * <p>JUnit loads this listener by itself (it is registered in {@code META-INF/services}), so
 * putting {@code flightcheck-junit} on the test classpath is all the set-up there is. It does
 * nothing until a side is given, as for scenarios ({@code FLIGHTCHECK_LABEL=base|head}, see
 * {@link RunSettings}); then each test plan is one recording,
 * {@code <output dir>/<label>/tests/run-<n>-<pid>-<plan>.jfr}, with a {@code flightcheck.Test}
 * event around every test. Set {@code FLIGHTCHECK_TESTS=false} to record only
 * {@link FlightcheckScenario}s, which are left to their own extension in any case.
 *
 * <p>Each test event also carries what the test's thread allocated, read from the JVM's exact
 * per-thread counter: allocation samples come about once per TLAB, too coarse for a single test.
 */
public final class TestRecorder implements TestExecutionListener {

    private static final AtomicInteger TEST_PLANS = new AtomicInteger();

    /** A test that has started and not finished yet. */
    private record Running(TestEvent event, Thread thread, long allocatedAtStart) {}

    private final Function<String, String> environment;
    private final Map<String, Running> running = new ConcurrentHashMap<>();
    private volatile Recording recording;
    private volatile Path file;

    public TestRecorder() {
        this(System::getenv);
    }

    TestRecorder(Function<String, String> environment) {
        this.environment = environment;
    }

    @Override
    public void testPlanExecutionStarted(TestPlan testPlan) {
        Function<String, Optional<String>> parameters =
                key -> testPlan.getConfigurationParameters().get(key);
        if (!RunSettings.recordsTests(environment, parameters)) {
            return;
        }
        RunSettings.find(environment, parameters).ifPresent(settings -> {
            warmUp();
            file = settings.testRecordingFile(ProcessHandle.current().pid() + "-" + TEST_PLANS.incrementAndGet());
            var newRecording = new Recording(Flightcheck.configuration());
            newRecording.setName("flightcheck tests");
            newRecording.setToDisk(true);
            newRecording.start();
            recording = newRecording;
        });
    }

    @Override
    public void executionStarted(TestIdentifier identifier) {
        if (recording == null || !isRecorded(identifier)) {
            return;
        }
        var event = new TestEvent();
        event.test = TestNames.of(identifier);
        var test = new Running(event, Thread.currentThread(), allocatedByThisThread());
        running.put(identifier.getUniqueId(), test);
        // Last, so that none of the listener's own work falls inside the test.
        event.begin();
    }

    @Override
    public void executionFinished(TestIdentifier identifier, TestExecutionResult result) {
        var test = running.remove(identifier.getUniqueId());
        if (test == null) {
            return;
        }
        // First, for the same reason.
        test.event().end();
        long allocatedNow = allocatedByThisThread();
        boolean measurable =
                test.thread() == Thread.currentThread() && test.allocatedAtStart() >= 0 && allocatedNow >= 0;
        test.event().allocatedBytes = measurable ? allocatedNow - test.allocatedAtStart() : -1;
        test.event().commit();
    }

    @Override
    public void testPlanExecutionFinished(TestPlan testPlan) {
        var finished = recording;
        if (finished == null) {
            return;
        }
        recording = null;
        try (finished) {
            finished.stop();
            Files.createDirectories(file.getParent());
            finished.dump(file);
        } catch (IOException e) {
            throw new UncheckedIOException("flightcheck could not write " + file, e);
        }
    }

    /**
     * Loads what the listener needs before any test runs, so that the first test is not charged
     * with the listener's own class loading.
     */
    private static void warmUp() {
        allocatedByThisThread();
        new TestEvent().begin();
    }

    /** Tests, not containers; {@link FlightcheckScenario}s record themselves. */
    private static boolean isRecorded(TestIdentifier identifier) {
        return identifier.isTest() && !identifier.getTags().contains(TestTag.create(FlightcheckScenario.TAG));
    }

    /** Bytes the current thread has allocated so far; negative if the JVM cannot tell. */
    private static long allocatedByThisThread() {
        if (ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean threads
                && threads.isThreadAllocatedMemorySupported()
                && threads.isThreadAllocatedMemoryEnabled()) {
            return threads.getCurrentThreadAllocatedBytes();
        }
        return -1;
    }
}
