package io.github.christianivanov.flightcheck.core;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * What a recording says about itself.
 *
 * @param source        the {@code .jfr} file
 * @param scenarios     scenario names found in iteration or test markers, sorted; empty without markers
 * @param iterations    number of executions measured: iteration markers, or runs of the test
 * @param measured      length of the measured window
 * @param normalization what metric values are divided by
 * @param jvmVersion    JVM version string, empty if unknown
 * @param jvmArguments  JVM arguments, empty if unknown
 * @param unmeasured    metrics without a value, and why
 * @param untimedEvents events stamped before the recording started, which could not be placed in
 *                      the measured window and were counted anyway (see {@link SnapshotReader})
 */
public record RecordingMeta(
        Path source,
        SortedSet<String> scenarios,
        long iterations,
        Duration measured,
        Normalization normalization,
        String jvmVersion,
        String jvmArguments,
        Map<MetricId, Unmeasured> unmeasured,
        long untimedEvents) {

    public RecordingMeta {
        Objects.requireNonNull(source, "source");
        scenarios = Collections.unmodifiableSortedSet(new TreeSet<>(scenarios));
        Objects.requireNonNull(measured, "measured");
        Objects.requireNonNull(normalization, "normalization");
        jvmVersion = Objects.requireNonNullElse(jvmVersion, "");
        jvmArguments = Objects.requireNonNullElse(jvmArguments, "");
        unmeasured = unmeasured.isEmpty() ? Map.of() : Collections.unmodifiableMap(new EnumMap<>(unmeasured));
    }
}
