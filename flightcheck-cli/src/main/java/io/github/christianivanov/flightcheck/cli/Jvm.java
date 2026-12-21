package io.github.christianivanov.flightcheck.cli;

import io.github.christianivanov.flightcheck.core.MetricSnapshot;
import java.util.Collection;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** JVM names for humans. */
final class Jvm {

    private Jvm() {}

    /** {@code OpenJDK 64-Bit Server VM (21.0.5+11-LTS) for linux-amd64 ...} to its first part. */
    static String shortName(String version) {
        int details = version.indexOf(" for ");
        return details > 0 ? version.substring(0, details) : version;
    }

    /** The JVM most of the recordings were made on; empty if none says. */
    static String mostCommon(Collection<MetricSnapshot> snapshots) {
        return snapshots.stream()
                .map(s -> shortName(s.meta().jvmVersion()))
                .filter(name -> !name.isBlank())
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()))
                .entrySet()
                .stream()
                .max(Map.Entry.<String, Long>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey)
                .orElse("");
    }
}
