package io.github.christianivanov.flightcheck.core;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Normalized metrics of one recording.
 *
 * @param meta     what the recording says about itself
 * @param globals  whole-recording value per metric
 * @param byFrame  value per metric and application frame (see {@link AppPackages})
 * @param leaves   per metric and application frame, the leaf frame that carried most of the
 *                 value, for example {@code StringBuilder.append} under {@code OrderMapper.toDto}
 * @param callers  per application frame, the other application frames seen above it in its
 *                 stacks; attribution uses them to find changed callers
 */
public record MetricSnapshot(
        RecordingMeta meta,
        Map<MetricId, Double> globals,
        Map<MetricId, Map<FrameKey, Double>> byFrame,
        Map<MetricId, Map<FrameKey, FrameKey>> leaves,
        Map<FrameKey, Set<FrameKey>> callers) {

    public MetricSnapshot {
        globals = Collections.unmodifiableMap(new EnumMap<>(globals));
        byFrame = immutableByMetric(byFrame);
        leaves = immutableByMetric(leaves);
        callers = Map.copyOf(callers);
    }

    /** Global value of {@code metric}, empty when the recording could not measure it. */
    public Optional<Double> global(MetricId metric) {
        return Optional.ofNullable(globals.get(metric));
    }

    /** Values of {@code metric} per application frame; empty if none. */
    public Map<FrameKey, Double> frames(MetricId metric) {
        return byFrame.getOrDefault(metric, Map.of());
    }

    /** Value of {@code metric} attributed to {@code frame}; zero if none. */
    public double frame(MetricId metric, FrameKey frame) {
        return frames(metric).getOrDefault(frame, 0.0);
    }

    /** Whether the recording had the JFR events needed for {@code metric}. */
    public boolean measures(MetricId metric) {
        return !meta.missingMetrics().contains(metric);
    }

    private static <V> Map<MetricId, Map<FrameKey, V>> immutableByMetric(
            Map<MetricId, Map<FrameKey, V>> source) {
        var copy = new EnumMap<MetricId, Map<FrameKey, V>>(MetricId.class);
        source.forEach((metric, frames) -> copy.put(metric, Map.copyOf(frames)));
        return Collections.unmodifiableMap(copy);
    }
}
