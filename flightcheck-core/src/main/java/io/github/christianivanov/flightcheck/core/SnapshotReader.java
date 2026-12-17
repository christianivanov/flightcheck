package io.github.christianivanov.flightcheck.core;

import io.github.christianivanov.flightcheck.api.Flightcheck;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.stream.Collectors;
import jdk.jfr.EventType;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedStackTrace;
import jdk.jfr.consumer.RecordingFile;

/**
 * Reads a {@code .jfr} file into a {@link MetricSnapshot}.
 *
 * <p>The file is read twice. The first pass finds the iteration markers and the recording's
 * settings; the second aggregates the events that fall inside the measured window, so that
 * start-up and warm-up work in the same recording is left out.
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
    private static final Set<String> METRIC_EVENTS = Arrays.stream(MetricId.values())
            .flatMap(metric -> metric.sourceEvents().stream())
            .collect(Collectors.toUnmodifiableSet());

    private final AppPackages appPackages;

    public SnapshotReader(AppPackages appPackages) {
        this.appPackages = Objects.requireNonNull(appPackages, "appPackages");
    }

    public MetricSnapshot read(Path file) throws IOException {
        var header = readHeader(file);
        var aggregator = new Aggregator(header.window(), header.recordingStart(), header.carryOverSamples());
        try (var recording = new RecordingFile(file)) {
            while (recording.hasMoreEvents()) {
                aggregator.accept(recording.readEvent());
            }
        }

        boolean perIteration = header.iterations() > 0;
        double divisor = perIteration
                ? header.iterations()
                : Math.max(header.window().length().toNanos() / 1e9, 1e-9);
        var meta = new RecordingMeta(
                file,
                header.scenarios(),
                header.iterations(),
                header.window().length(),
                perIteration ? Normalization.PER_ITERATION : Normalization.PER_SECOND,
                header.jvmVersion(),
                header.jvmArguments(),
                header.missingMetrics(),
                aggregator.untimedEvents());
        return aggregator.snapshot(meta, divisor);
    }

    // ---------------------------------------------------------------- first pass

    private record Window(Instant start, Instant end) {

        static final Window EVERYTHING = new Window(Instant.MIN, Instant.MAX);

        boolean contains(Instant instant) {
            return !instant.isBefore(start) && !instant.isAfter(end);
        }

        Duration length() {
            return start == Instant.MIN ? Duration.ZERO : Duration.between(start, end);
        }
    }

    private record Header(
            Window window,
            long iterations,
            SortedSet<String> scenarios,
            String jvmVersion,
            String jvmArguments,
            Set<MetricId> missingMetrics,
            Map<Long, Instant> carryOverSamples,
            Instant recordingStart) {
    }

    private static Header readHeader(Path file) throws IOException {
        Instant firstEvent = null;
        Instant lastEvent = null;
        Instant firstIteration = null;
        Instant lastIteration = null;
        long iterations = 0;
        var scenarios = new TreeSet<String>();
        String jvmVersion = "";
        String jvmArguments = "";
        var enabledById = new HashMap<Long, Boolean>();
        var typeNames = new HashMap<Long, String>();
        var firstAllocationSample = new HashMap<Long, Instant>();
        Instant recordingStart = null;

        try (var recording = new RecordingFile(file)) {
            for (EventType type : recording.readEventTypes()) {
                typeNames.put(type.getId(), type.getName());
            }
            while (recording.hasMoreEvents()) {
                var event = recording.readEvent();
                Instant start = event.getStartTime();
                Instant end = event.getEndTime();
                firstEvent = min(firstEvent, start);
                lastEvent = max(lastEvent, end);
                switch (event.getEventType().getName()) {
                    case Flightcheck.ITERATION_EVENT -> {
                        iterations++;
                        firstIteration = min(firstIteration, start);
                        lastIteration = max(lastIteration, end);
                        String scenario = event.getString("scenario");
                        if (scenario != null && !scenario.isBlank()) {
                            scenarios.add(scenario);
                        }
                    }
                    case "jdk.JVMInformation" -> {
                        jvmVersion = Objects.requireNonNullElse(event.getString("jvmVersion"), "");
                        jvmArguments = Objects.requireNonNullElse(event.getString("jvmArguments"), "");
                    }
                    case "jdk.ObjectAllocationSample" -> {
                        var thread = event.getThread();
                        if (thread != null) {
                            firstAllocationSample.merge(thread.getId(), start, SnapshotReader::min);
                        }
                    }
                    case "jdk.ActiveSetting" -> {
                        // Written when the recording starts, so the earliest one marks the start.
                        recordingStart = min(recordingStart, start);
                        if ("enabled".equals(event.getString("name"))) {
                            enabledById.put(event.getLong("id"), "true".equals(event.getString("value")));
                        }
                    }
                    default -> {
                        // Aggregated in the second pass.
                    }
                }
            }
        }

        Window window;
        if (iterations > 0) {
            window = new Window(firstIteration, lastIteration);
        } else if (firstEvent != null) {
            window = new Window(max(firstEvent, recordingStart), lastEvent);
        } else {
            window = Window.EVERYTHING;
        }
        return new Header(window, iterations, scenarios, jvmVersion, jvmArguments,
                missingMetrics(enabledById, typeNames), firstAllocationSample,
                recordingStart == null ? Instant.MIN : recordingStart);
    }

    /**
     * Metrics none of whose source events were enabled. Without {@code jdk.ActiveSetting} in the
     * recording nothing is known, and every metric is assumed to be measured.
     */
    private static Set<MetricId> missingMetrics(Map<Long, Boolean> enabledById, Map<Long, String> typeNames) {
        if (enabledById.isEmpty()) {
            return Set.of();
        }
        var enabled = new HashSet<String>();
        enabledById.forEach((id, on) -> {
            if (on && typeNames.containsKey(id)) {
                enabled.add(typeNames.get(id));
            }
        });
        var missing = EnumSet.noneOf(MetricId.class);
        for (MetricId metric : MetricId.values()) {
            if (metric.sourceEvents().stream().noneMatch(enabled::contains)) {
                missing.add(metric);
            }
        }
        return missing;
    }

    private static Instant min(Instant current, Instant candidate) {
        return current == null || candidate.isBefore(current) ? candidate : current;
    }

    private static Instant max(Instant current, Instant candidate) {
        if (candidate == null) {
            return current;
        }
        return current == null || candidate.isAfter(current) ? candidate : current;
    }

    // ---------------------------------------------------------------- second pass

    /** Where an event's stack points: the application frame, the leaf and the callers above. */
    private record Attribution(FrameKey appFrame, FrameKey leaf, List<FrameKey> appCallers) {
    }

    private final class Aggregator {

        private final Window window;
        private final Instant recordingStart;
        private long untimedEvents;
        private final EnumMap<MetricId, Double> totals = new EnumMap<>(MetricId.class);
        private final EnumMap<MetricId, Map<FrameKey, Double>> frameTotals = new EnumMap<>(MetricId.class);
        private final EnumMap<MetricId, Map<FrameKey, Map<FrameKey, Double>>> leafTotals =
                new EnumMap<>(MetricId.class);
        private final Map<FrameKey, Set<FrameKey>> callers = new HashMap<>();
        private final Map<Long, Instant> carryOverSamples;
        private long cpuSamples;

        Aggregator(Window window, Instant recordingStart, Map<Long, Instant> carryOverSamples) {
            this.window = window;
            this.recordingStart = recordingStart;
            this.carryOverSamples = new HashMap<>(carryOverSamples);
        }

        void accept(RecordedEvent event) {
            String type = event.getEventType().getName();
            if (type.equals("jdk.ObjectAllocationSample") && isCarryOver(event)) {
                return;
            }
            if (!METRIC_EVENTS.contains(type)) {
                return;
            }
            Instant start = event.getStartTime();
            if (start.isBefore(recordingStart)) {
                // Impossible timestamp: JDK 25 stamps jdk.JavaExceptionThrow with a stale time
                // from before the recording. The event cannot be placed, so it is kept.
                untimedEvents++;
            } else if (!window.contains(start)) {
                return;
            }
            switch (type) {
                case "jdk.ObjectAllocationSample" -> add(event, MetricId.ALLOC_BYTES, event.getLong("weight"));
                case "jdk.ExecutionSample" -> {
                    cpuSamples++;
                    add(event, MetricId.CPU_SAMPLES_SHARE, 1);
                }
                case "jdk.JavaMonitorEnter" -> add(event, MetricId.MONITOR_BLOCKED_NANOS, nanos(event));
                case "jdk.JavaMonitorWait" -> add(event, MetricId.MONITOR_WAIT_NANOS, nanos(event));
                case "jdk.ThreadPark" -> add(event, MetricId.PARK_NANOS, nanos(event));
                case "jdk.SocketRead" -> io(event, MetricId.SOCKET_OPS, MetricId.SOCKET_BYTES, "bytesRead");
                case "jdk.SocketWrite" -> io(event, MetricId.SOCKET_OPS, MetricId.SOCKET_BYTES, "bytesWritten");
                case "jdk.FileRead" -> io(event, MetricId.FILE_OPS, MetricId.FILE_BYTES, "bytesRead");
                case "jdk.FileWrite" -> io(event, MetricId.FILE_OPS, MetricId.FILE_BYTES, "bytesWritten");
                case "jdk.JavaExceptionThrow" -> add(event, MetricId.EXCEPTIONS, 1);
                case "jdk.GarbageCollection" -> {
                    addGlobal(MetricId.GC_COUNT, 1);
                    addGlobal(MetricId.GC_PAUSE_NANOS, event.getDuration("sumOfPauses").toNanos());
                }
                case "jdk.VirtualThreadPinned" -> {
                    var attribution = attribute(event);
                    add(attribution, MetricId.VT_PINNED_COUNT, 1);
                    add(attribution, MetricId.VT_PINNED_NANOS, nanos(event));
                }
                default -> {
                    // Not a metric event.
                }
            }
        }

        /** Whether {@code event} is its thread's carry-over sample; each is skipped once. */
        private boolean isCarryOver(RecordedEvent event) {
            var thread = event.getThread();
            return thread != null
                    && carryOverSamples.remove(thread.getId(), event.getStartTime());
        }

        long untimedEvents() {
            return untimedEvents;
        }

        private void io(RecordedEvent event, MetricId ops, MetricId bytes, String bytesField) {
            var attribution = attribute(event);
            add(attribution, ops, 1);
            add(attribution, bytes, Math.max(0, event.getLong(bytesField)));
        }

        private void add(RecordedEvent event, MetricId metric, double value) {
            add(attribute(event), metric, value);
        }

        private void add(Attribution attribution, MetricId metric, double value) {
            boolean inApp = attribution.appFrame() != null;
            if (metric.hasGlobal() && (inApp || metric.scope() == MetricId.Scope.ALL_THREADS)) {
                addGlobal(metric, value);
            }
            if (!inApp) {
                return;
            }
            var frame = attribution.appFrame();
            frameTotals.computeIfAbsent(metric, m -> new HashMap<>()).merge(frame, value, Double::sum);
            if (attribution.leaf() != null) {
                leafTotals.computeIfAbsent(metric, m -> new HashMap<>())
                        .computeIfAbsent(frame, f -> new HashMap<>())
                        .merge(attribution.leaf(), value, Double::sum);
            }
            if (!attribution.appCallers().isEmpty()) {
                callers.computeIfAbsent(frame, f -> new LinkedHashSet<>()).addAll(attribution.appCallers());
            }
        }

        private void addGlobal(MetricId metric, double value) {
            totals.merge(metric, value, Double::sum);
        }

        private Attribution attribute(RecordedEvent event) {
            RecordedStackTrace stack = event.getStackTrace();
            if (stack == null) {
                return new Attribution(null, null, List.of());
            }
            FrameKey leaf = null;
            FrameKey appFrame = null;
            var appCallers = new ArrayList<FrameKey>();
            for (RecordedFrame frame : stack.getFrames()) {
                var method = frame.getMethod();
                if (method == null || method.getType() == null) {
                    continue;
                }
                var key = FrameKey.of(method);
                if (leaf == null) {
                    leaf = key;
                }
                if (method.isHidden() || !appPackages.contains(key.className())) {
                    continue;
                }
                if (appFrame == null) {
                    appFrame = key;
                } else if (!key.equals(appFrame)) {
                    appCallers.add(key);
                }
            }
            return new Attribution(appFrame, leaf, appCallers);
        }

        MetricSnapshot snapshot(RecordingMeta meta, double divisor) {
            var globals = new EnumMap<MetricId, Double>(MetricId.class);
            for (MetricId metric : MetricId.values()) {
                if (metric.hasGlobal() && !meta.missingMetrics().contains(metric)) {
                    globals.put(metric, totals.getOrDefault(metric, 0.0) / divisor);
                }
            }

            var byFrame = new EnumMap<MetricId, Map<FrameKey, Double>>(MetricId.class);
            frameTotals.forEach((metric, frames) -> {
                double scale = metric == MetricId.CPU_SAMPLES_SHARE ? cpuSamples : divisor;
                var normalized = new HashMap<FrameKey, Double>();
                frames.forEach((frame, total) -> normalized.put(frame, total / scale));
                byFrame.put(metric, normalized);
            });

            var leaves = new EnumMap<MetricId, Map<FrameKey, FrameKey>>(MetricId.class);
            leafTotals.forEach((metric, frames) -> {
                var dominant = new HashMap<FrameKey, FrameKey>();
                frames.forEach((frame, byLeaf) -> byLeaf.entrySet().stream()
                        .max(Map.Entry.<FrameKey, Double>comparingByValue()
                                .thenComparing(Map.Entry::getKey, Comparator.reverseOrder()))
                        .ifPresent(e -> dominant.put(frame, e.getKey())));
                leaves.put(metric, dominant);
            });

            var callerSets = new HashMap<FrameKey, Set<FrameKey>>();
            callers.forEach((frame, set) -> callerSets.put(frame, Set.copyOf(set)));

            return new MetricSnapshot(meta, globals, byFrame, leaves, callerSets);
        }
    }

    private static double nanos(RecordedEvent event) {
        return event.getDuration().toNanos();
    }
}
