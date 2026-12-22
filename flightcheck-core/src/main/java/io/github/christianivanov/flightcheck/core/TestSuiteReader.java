package io.github.christianivanov.flightcheck.core;

import io.github.christianivanov.flightcheck.core.RecordingHeader.TestExecution;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;

/**
 * Reads the recording of a whole test suite, made by the JUnit listener, into one snapshot per
 * test.
 *
 * <p><b>Which test an event belongs to.</b> The one running at the event's timestamp (see
 * {@link TestTimeline}). Tests usually run one after another; when they overlap, the one on the
 * event's thread wins, and an event that still cannot be placed is left out. So is everything
 * between tests: class set-up, a Spring context starting, JUnit itself.
 *
 * <p><b>Allocation.</b> A test's global allocation is the exact count the listener took from the
 * test's own thread, not the sampled estimate: the JVM samples about once per TLAB, far too
 * coarse for a single execution of a test. The per-method breakdown still comes from samples.
 *
 * <p><b>Garbage collections</b> are not compared: see {@link Unmeasured#CAUSED_BY_EARLIER_TESTS}.
 *
 * <p><b>Untimed events.</b> Some JDKs stamp every event of a type with an impossible time (JDK 25 and 26
 * every {@code jdk.JavaExceptionThrow}), so its events cannot be placed in a test. Their metrics
 * are {@link Unmeasured#NOT_PER_TEST} in each test's snapshot and compared instead in one more
 * snapshot, {@value #ALL_TESTS}, which totals them across the whole run, method by method.
 */
final class TestSuiteReader {

    /** Name of the snapshot that holds what cannot be told apart per test. */
    static final String ALL_TESTS = "all tests";

    private static final Set<MetricId> GARBAGE_COLLECTION = Set.of(MetricId.GC_COUNT, MetricId.GC_PAUSE_NANOS);

    private final AppPackages appPackages;
    private final Path file;
    private final RecordingHeader header;
    private final Set<String> untimedEventTypes;
    private final Set<MetricId> notPerTest;

    TestSuiteReader(AppPackages appPackages, Path file, RecordingHeader header) {
        this.appPackages = appPackages;
        this.file = file;
        this.header = header;
        this.untimedEventTypes = header.untimedEventTypes();
        this.notPerTest = metricsFrom(untimedEventTypes);
        this.notPerTest.removeAll(GARBAGE_COLLECTION);
    }

    Map<String, MetricSnapshot> read() throws IOException {
        var timeline = new TestTimeline(header.testExecutions());
        var carryOver = new CarryOverSamples(header);
        var perTest = new HashMap<String, MetricAggregator>();
        var allTests = new MetricAggregator(appPackages);
        long untimedEvents = 0;

        try (var recording = new RecordingFile(file)) {
            while (recording.hasMoreEvents()) {
                var event = recording.readEvent();
                if (!SnapshotReader.isMetricEvent(event) || carryOver.isCarryOver(event)) {
                    continue;
                }
                if (untimedEventTypes.contains(event.getEventType().getName())) {
                    allTests.add(event);
                    if (event.getStartTime().isBefore(header.recordingStart())) {
                        untimedEvents++;
                    }
                    continue;
                }
                timeline.testAt(event.getStartTime(), threadOf(event))
                        .ifPresent(test -> perTest.computeIfAbsent(test, t -> new MetricAggregator(appPackages))
                                .add(event));
            }
        }

        var snapshots = new TreeMap<String, MetricSnapshot>();
        executionsByTest().forEach((test, executions) -> {
            var aggregator = perTest.getOrDefault(test, new MetricAggregator(appPackages));
            snapshots.put(test, testSnapshot(test, executions, aggregator));
        });
        if (!notPerTest.isEmpty()) {
            snapshots.put(ALL_TESTS, allTestsSnapshot(allTests, untimedEvents));
        }
        return snapshots;
    }

    private MetricSnapshot testSnapshot(String test, List<TestExecution> executions, MetricAggregator aggregator) {
        boolean allocationMeasured = executions.stream().allMatch(execution -> execution.allocatedBytes() >= 0);
        if (allocationMeasured) {
            aggregator.replaceTotal(
                    MetricId.ALLOC_BYTES,
                    executions.stream().mapToLong(TestExecution::allocatedBytes).sum());
        }

        var unmeasured = unmeasuredInAnyTestSuite();
        notPerTest.forEach(metric -> unmeasured.putIfAbsent(metric, Unmeasured.NOT_PER_TEST));
        var meta = new RecordingMeta(
                file,
                new TreeSet<>(Set.of(test)),
                executions.size(),
                totalLength(executions),
                Normalization.PER_ITERATION,
                header.jvmVersion(),
                header.jvmArguments(),
                unmeasured,
                0);
        return aggregator.snapshot(meta, executions.size());
    }

    private MetricSnapshot allTestsSnapshot(MetricAggregator aggregator, long untimedEvents) {
        var unmeasured = unmeasuredInAnyTestSuite();
        for (MetricId metric : MetricId.values()) {
            if (!notPerTest.contains(metric)) {
                unmeasured.putIfAbsent(metric, Unmeasured.COMPARED_PER_TEST);
            }
        }
        var executions = header.testExecutions();
        var meta = new RecordingMeta(
                file,
                new TreeSet<>(Set.of(ALL_TESTS)),
                executions.size(),
                totalLength(executions),
                Normalization.PER_RUN,
                header.jvmVersion(),
                header.jvmArguments(),
                unmeasured,
                untimedEvents);
        return aggregator.snapshot(meta, 1);
    }

    private Map<MetricId, Unmeasured> unmeasuredInAnyTestSuite() {
        var unmeasured = SnapshotReader.notRecorded(header);
        GARBAGE_COLLECTION.forEach(metric -> unmeasured.putIfAbsent(metric, Unmeasured.CAUSED_BY_EARLIER_TESTS));
        return unmeasured;
    }

    private Map<String, List<TestExecution>> executionsByTest() {
        return header.testExecutions().stream()
                .collect(Collectors.groupingBy(TestExecution::test, TreeMap::new, Collectors.toList()));
    }

    /** Metrics computed from any of {@code eventTypes}. */
    private static Set<MetricId> metricsFrom(Set<String> eventTypes) {
        var metrics = EnumSet.noneOf(MetricId.class);
        for (MetricId metric : MetricId.values()) {
            if (metric.sourceEvents().stream().anyMatch(eventTypes::contains)) {
                metrics.add(metric);
            }
        }
        return metrics;
    }

    private static long threadOf(RecordedEvent event) {
        var thread = event.getThread();
        return thread == null ? TestTimeline.NO_THREAD : thread.getId();
    }

    private static Duration totalLength(List<TestExecution> executions) {
        return executions.stream().map(TestExecution::length).reduce(Duration.ZERO, Duration::plus);
    }
}
