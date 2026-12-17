package io.github.christianivanov.flightcheck.core;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;

/**
 * Reads a {@code .jfr} file into {@link MetricSnapshot}s.
 *
 * <p>A recording holds either one scenario, marked by {@code flightcheck.Iteration} events, or a
 * whole test suite, marked by the {@code flightcheck.Test} events of the JUnit listener (see
 * {@link TestSuiteReader}). The file is read twice. The first pass ({@link RecordingHeader})
 * finds the markers and the recording's settings; the second adds up the events that fall inside
 * what was measured, so that start-up and warm-up work in the same recording is left out.
 *
 * <p><b>Allocation carry-over.</b> The weight of a {@code jdk.ObjectAllocationSample} is the
 * number of bytes its thread allocated since the JVM last tried to sample it. Nothing resets
 * that baseline when a recording starts, so the chronologically first sample of each thread
 * carries everything the thread allocated before: a warm-up, an earlier recording, start-up.
 * Measured on JDK 21 and 25 it can be hundreds of megabytes. That one sample per thread is
 * dropped ({@link CarryOverSamples}). With the bundled settings (throttling off) the remaining
 * weights add up to within 1&nbsp;% of the thread's real allocation.
 *
 * <p><b>Untimed events.</b> An event stamped before the recording started cannot be placed in the
 * window. JDK 25 and 26 do this to every {@code jdk.JavaExceptionThrow} (JDK 21 does not). In a
 * scenario recording such events are counted, and {@link RecordingMeta#untimedEvents()} says how
 * many there were: with iteration markers recorded from the start of the workload, as the JUnit
 * extension does, the count is exact; in a recording that also covers start-up, it includes
 * start-up exceptions.
 */
public final class SnapshotReader {

    /** Every JFR event some metric is computed from. */
    static final Set<String> METRIC_EVENTS = Arrays.stream(MetricId.values())
            .flatMap(metric -> metric.sourceEvents().stream())
            .collect(Collectors.toUnmodifiableSet());

    private final AppPackages appPackages;

    public SnapshotReader(AppPackages appPackages) {
        this.appPackages = Objects.requireNonNull(appPackages, "appPackages");
    }

    /** Reads a recording of one scenario. */
    public MetricSnapshot read(Path file) throws IOException {
        return readScenario(file, RecordingHeader.read(file));
    }

    /**
     * Reads a recording into snapshots by scenario: one per test for a recording of a test suite,
     * otherwise a single one named {@code scenario}.
     */
    public Map<String, MetricSnapshot> readAll(Path file, String scenario) throws IOException {
        var header = RecordingHeader.read(file);
        if (header.testExecutions().isEmpty()) {
            return Map.of(scenario, readScenario(file, header));
        }
        return new TestSuiteReader(appPackages, file, header).read();
    }

    private MetricSnapshot readScenario(Path file, RecordingHeader header) throws IOException {
        var window = header.window();
        var carryOver = new CarryOverSamples(header);
        var aggregator = new MetricAggregator(appPackages);
        long untimedEvents = 0;
        try (var recording = new RecordingFile(file)) {
            while (recording.hasMoreEvents()) {
                var event = recording.readEvent();
                if (!isMetricEvent(event) || carryOver.isCarryOver(event)) {
                    continue;
                }
                if (event.getStartTime().isBefore(header.recordingStart())) {
                    // Cannot be placed in the window, but the recording is all one scenario.
                    untimedEvents++;
                    aggregator.add(event);
                } else if (window.contains(event.getStartTime())) {
                    aggregator.add(event);
                }
            }
        }

        boolean hasIterations = header.iterations() > 0;
        double seconds = Math.max(window.length().toNanos() / 1e9, 1e-9);
        var meta = new RecordingMeta(
                file,
                header.scenarios(),
                header.iterations(),
                window.length(),
                hasIterations ? Normalization.PER_ITERATION : Normalization.PER_SECOND,
                header.jvmVersion(),
                header.jvmArguments(),
                notRecorded(header),
                untimedEvents);
        return aggregator.snapshot(meta, hasIterations ? header.iterations() : seconds);
    }

    static boolean isMetricEvent(RecordedEvent event) {
        return METRIC_EVENTS.contains(event.getEventType().getName());
    }

    static Map<MetricId, Unmeasured> notRecorded(RecordingHeader header) {
        var unmeasured = new EnumMap<MetricId, Unmeasured>(MetricId.class);
        header.notRecordedMetrics().forEach(metric -> unmeasured.put(metric, Unmeasured.NOT_RECORDED));
        return unmeasured;
    }
}
