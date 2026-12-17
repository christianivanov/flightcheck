package io.github.christianivanov.flightcheck.core;

import io.github.christianivanov.flightcheck.api.Flightcheck;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import jdk.jfr.EventType;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;

/**
 * What the first pass over a recording learns before any metric is counted: the measured window,
 * the iterations, the JVM, which events were enabled, and where each thread's allocation
 * carry-over sample is (see {@link SnapshotReader}).
 */
final class RecordingHeader {

    /** The span of time whose events count. */
    record Window(Instant start, Instant end) {

        static final Window EVERYTHING = new Window(Instant.MIN, Instant.MAX);

        boolean contains(Instant instant) {
            return !instant.isBefore(start) && !instant.isAfter(end);
        }

        Duration length() {
            return start.equals(Instant.MIN) ? Duration.ZERO : Duration.between(start, end);
        }
    }

    private Instant firstEvent;
    private Instant lastEvent;
    private Instant firstIteration;
    private Instant lastIteration;
    private Instant recordingStart;
    private long iterations;
    private final SortedSet<String> scenarios = new TreeSet<>();
    private String jvmVersion = "";
    private String jvmArguments = "";
    private final Map<Long, String> eventTypeNames = new HashMap<>();
    private final Map<Long, Boolean> enabledByEventTypeId = new HashMap<>();
    private final Map<Long, Instant> firstAllocationSampleByThread = new HashMap<>();

    private RecordingHeader() {
    }

    static RecordingHeader read(Path file) throws IOException {
        var header = new RecordingHeader();
        try (var recording = new RecordingFile(file)) {
            for (EventType type : recording.readEventTypes()) {
                header.eventTypeNames.put(type.getId(), type.getName());
            }
            while (recording.hasMoreEvents()) {
                header.accept(recording.readEvent());
            }
        }
        return header;
    }

    private void accept(RecordedEvent event) {
        firstEvent = earliest(firstEvent, event.getStartTime());
        lastEvent = latest(lastEvent, event.getEndTime());
        switch (event.getEventType().getName()) {
            case Flightcheck.ITERATION_EVENT -> onIteration(event);
            case "jdk.JVMInformation" -> {
                jvmVersion = Objects.requireNonNullElse(event.getString("jvmVersion"), "");
                jvmArguments = Objects.requireNonNullElse(event.getString("jvmArguments"), "");
            }
            case "jdk.ActiveSetting" -> onActiveSetting(event);
            case "jdk.ObjectAllocationSample" -> {
                var thread = event.getThread();
                if (thread != null) {
                    firstAllocationSampleByThread.merge(thread.getId(), event.getStartTime(), RecordingHeader::earliest);
                }
            }
            default -> {
                // Counted in the second pass.
            }
        }
    }

    private void onIteration(RecordedEvent event) {
        iterations++;
        firstIteration = earliest(firstIteration, event.getStartTime());
        lastIteration = latest(lastIteration, event.getEndTime());
        String scenario = event.getString("scenario");
        if (scenario != null && !scenario.isBlank()) {
            scenarios.add(scenario);
        }
    }

    private void onActiveSetting(RecordedEvent event) {
        // JFR writes the settings when a recording starts, so the earliest one marks the start.
        recordingStart = earliest(recordingStart, event.getStartTime());
        if ("enabled".equals(event.getString("name"))) {
            enabledByEventTypeId.put(event.getLong("id"), "true".equals(event.getString("value")));
        }
    }

    // ---------------------------------------------------------------- what the pass learned

    /**
     * From the first iteration to the last; without iteration markers, the whole recording
     * (from its start, so that events with impossible earlier timestamps do not stretch it).
     */
    Window window() {
        if (iterations > 0) {
            return new Window(firstIteration, lastIteration);
        }
        if (firstEvent == null) {
            return Window.EVERYTHING;
        }
        return new Window(latest(firstEvent, recordingStart), lastEvent);
    }

    /** When the recording started; {@link Instant#MIN} if the recording does not say. */
    Instant recordingStart() {
        return recordingStart == null ? Instant.MIN : recordingStart;
    }

    long iterations() {
        return iterations;
    }

    SortedSet<String> scenarios() {
        return scenarios;
    }

    String jvmVersion() {
        return jvmVersion;
    }

    String jvmArguments() {
        return jvmArguments;
    }

    /** Start time of each thread's chronologically first allocation sample, by JFR thread id. */
    Map<Long, Instant> carryOverSamples() {
        return firstAllocationSampleByThread;
    }

    /**
     * Metrics none of whose source events were enabled, so their value is unknown rather than
     * zero. A recording without {@code jdk.ActiveSetting} says nothing, and every metric is assumed
     * measured.
     */
    Set<MetricId> missingMetrics() {
        if (enabledByEventTypeId.isEmpty()) {
            return Set.of();
        }
        var enabledEvents = new TreeSet<String>();
        enabledByEventTypeId.forEach((typeId, enabled) -> {
            if (enabled && eventTypeNames.containsKey(typeId)) {
                enabledEvents.add(eventTypeNames.get(typeId));
            }
        });
        var missing = EnumSet.noneOf(MetricId.class);
        for (MetricId metric : MetricId.values()) {
            if (metric.sourceEvents().stream().noneMatch(enabledEvents::contains)) {
                missing.add(metric);
            }
        }
        return missing;
    }

    private static Instant earliest(Instant current, Instant candidate) {
        if (candidate == null) {
            return current;
        }
        return current == null || candidate.isBefore(current) ? candidate : current;
    }

    private static Instant latest(Instant current, Instant candidate) {
        if (candidate == null) {
            return current;
        }
        return current == null || candidate.isAfter(current) ? candidate : current;
    }
}
