package io.github.christianivanov.flightcheck.diff;

import io.github.christianivanov.flightcheck.core.MetricId;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Settings of a comparison.
 *
 * @param alpha      false discovery rate for the Benjamini–Hochberg procedure
 * @param minRuns    fewest runs per side a scenario needs to be compared at all
 * @param thresholds per-metric materiality thresholds; every metric must have one
 */
public record DiffConfig(double alpha, int minRuns, Map<MetricId, Threshold> thresholds) {

    private static final double KIB = 1024;
    private static final double MICROSECOND = 1_000;

    public DiffConfig {
        if (alpha <= 0 || alpha >= 1) {
            throw new IllegalArgumentException("alpha must be between 0 and 1, not " + alpha);
        }
        if (minRuns < 2) {
            throw new IllegalArgumentException("minRuns must be at least 2, not " + minRuns);
        }
        var copy = new EnumMap<MetricId, Threshold>(MetricId.class);
        copy.putAll(thresholds);
        for (MetricId metric : MetricId.values()) {
            if (!copy.containsKey(metric)) {
                throw new IllegalArgumentException("no threshold for " + metric);
            }
        }
        thresholds = Collections.unmodifiableMap(copy);
    }

    /**
     * Defaults: α = 0.05 and at least 4 runs per side. With 3 runs per side the smallest p-value
     * Mann–Whitney can produce is 0.1, so nothing could ever be significant; with 4 it is 0.029.
     * Thresholds follow how stable each metric is on a shared CI runner.
     */
    public static DiffConfig defaults() {
        var thresholds = new EnumMap<MetricId, Threshold>(MetricId.class);
        thresholds.put(MetricId.ALLOC_BYTES, Threshold.of(0.10, 512, Reliability.HIGH));
        thresholds.put(MetricId.SOCKET_OPS, new Threshold(0.10, 0.1, 1.0, Reliability.HIGH));
        thresholds.put(MetricId.FILE_OPS, new Threshold(0.10, 0.1, 1.0, Reliability.HIGH));
        thresholds.put(MetricId.SOCKET_BYTES, Threshold.of(0.20, KIB, Reliability.HIGH));
        thresholds.put(MetricId.FILE_BYTES, Threshold.of(0.20, KIB, Reliability.HIGH));
        // Any new exception counts, as long as it happens at least once every 100 iterations.
        thresholds.put(MetricId.EXCEPTIONS, Threshold.of(0, 0.01, Reliability.HIGH));
        thresholds.put(MetricId.VT_PINNED_COUNT, Threshold.of(0, 0.01, Reliability.HIGH));
        thresholds.put(MetricId.VT_PINNED_NANOS, Threshold.of(0.20, 10 * MICROSECOND, Reliability.MEDIUM));
        thresholds.put(MetricId.MONITOR_BLOCKED_NANOS, Threshold.of(0.20, 10 * MICROSECOND, Reliability.MEDIUM));
        thresholds.put(MetricId.MONITOR_WAIT_NANOS, Threshold.of(0.20, 10 * MICROSECOND, Reliability.MEDIUM));
        thresholds.put(MetricId.PARK_NANOS, Threshold.of(0.20, 10 * MICROSECOND, Reliability.MEDIUM));
        thresholds.put(MetricId.GC_COUNT, Threshold.of(0.25, 0.0001, Reliability.MEDIUM));
        thresholds.put(MetricId.GC_PAUSE_NANOS, Threshold.of(0.25, 10 * MICROSECOND, Reliability.LOW));
        thresholds.put(MetricId.CPU_SAMPLES_SHARE, Threshold.of(0.25, 0.02, Reliability.LOW));
        return new DiffConfig(0.05, 4, thresholds);
    }

    public Threshold threshold(MetricId metric) {
        return thresholds.get(metric);
    }

    public DiffConfig withAlpha(double newAlpha) {
        return new DiffConfig(newAlpha, minRuns, thresholds);
    }
}
