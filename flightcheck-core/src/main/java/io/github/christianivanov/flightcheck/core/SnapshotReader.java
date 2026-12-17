package io.github.christianivanov.flightcheck.core;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import jdk.jfr.consumer.RecordingFile;

/**
 * Reads a {@code .jfr} file into a {@link MetricSnapshot}.
 *
 * <p>The file is read twice. The first pass ({@link RecordingHeader}) finds the iteration markers
 * and the recording's settings; the second ({@link MetricAggregator}) adds up the events that
 * fall inside the measured window, so that start-up and warm-up work in the same recording is
 * left out.
 *
 * <p><b>Allocation carry-over.</b> The weight of a {@code jdk.ObjectAllocationSample} is the
 * number of bytes its thread allocated since the JVM last tried to sample it. Nothing resets
 * that baseline when a recording starts, so the chronologically first sample of each thread
 * carries everything the thread allocated before: a warm-up, an earlier recording, start-up.
 * Measured on JDK 21 and 25 it can be hundreds of megabytes. That one sample per thread is
 * dropped. With the bundled settings (throttling off) the remaining weights add up to within
 * 1&nbsp;% of the thread's real allocation.
 *
 * <p><b>Untimed events.</b> An event stamped before the recording started cannot be placed in the
 * window. JDK 25 does this to every {@code jdk.JavaExceptionThrow} (JDK 21 does not). Such events
 * are counted, and {@link RecordingMeta#untimedEvents()} says how many there were: with
 * iteration markers recorded from the start of the workload, as the JUnit extension does, the
 * count is exact; in a recording that also covers start-up, it includes start-up exceptions.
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

    public MetricSnapshot read(Path file) throws IOException {
        var header = RecordingHeader.read(file);

        var aggregator = new MetricAggregator(appPackages, header);
        try (var recording = new RecordingFile(file)) {
            while (recording.hasMoreEvents()) {
                aggregator.accept(recording.readEvent());
            }
        }

        boolean hasIterations = header.iterations() > 0;
        double seconds = Math.max(header.window().length().toNanos() / 1e9, 1e-9);
        var meta = new RecordingMeta(
                file,
                header.scenarios(),
                header.iterations(),
                header.window().length(),
                hasIterations ? Normalization.PER_ITERATION : Normalization.PER_SECOND,
                header.jvmVersion(),
                header.jvmArguments(),
                header.missingMetrics(),
                aggregator.untimedEvents());
        return aggregator.snapshot(meta, hasIterations ? header.iterations() : seconds);
    }
}
