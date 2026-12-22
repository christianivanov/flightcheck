package io.github.christianivanov.flightcheck.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;

/**
 * Adds up the metric events it is given, globally and per application frame, then divides the
 * totals into a {@link MetricSnapshot}. Which events belong here is the caller's decision: those
 * in a scenario's window ({@link SnapshotReader}) or in one test ({@link TestSuiteReader}).
 *
 * <p><b>Class loading.</b> File operations made to load a class are left out. The JVM reads each
 * class from its jar once, in whichever test happens to need it first, so those reads say which
 * tests ran before, not what the code does; and they outnumber the application's own by far.
 */
final class MetricAggregator {

    /**
     * Where an event's stack points.
     *
     * @param appFrame     first frame in application code, from the top; null if there is none
     * @param leaf         the top frame outside JFR, where the event actually happened; null without a stack
     * @param appCallers   other application frames further down the stack
     * @param classLoading whether the event happened while loading a class
     */
    private record StackSummary(FrameKey appFrame, FrameKey leaf, List<FrameKey> appCallers, boolean classLoading) {

        static final StackSummary NONE = new StackSummary(null, null, List.of(), false);

        boolean inApplication() {
            return appFrame != null;
        }
    }

    /** On recent JDKs the top frame of an I/O event is the JFR event class that recorded it. */
    private static final String JFR_EVENT_CLASSES = "jdk.internal.event.";

    private final AppPackages appPackages;

    private final Map<MetricId, Double> totals = new EnumMap<>(MetricId.class);
    private final Map<MetricId, Map<FrameKey, Double>> totalsByFrame = new EnumMap<>(MetricId.class);
    private final Map<MetricId, Map<FrameKey, Map<FrameKey, Double>>> totalsByFrameAndLeaf =
            new EnumMap<>(MetricId.class);
    private final Map<FrameKey, Set<FrameKey>> callersByFrame = new HashMap<>();
    private long cpuSamples;

    MetricAggregator(AppPackages appPackages) {
        this.appPackages = appPackages;
    }

    /** Counts a metric event (one of {@link SnapshotReader#METRIC_EVENTS}). */
    void add(RecordedEvent event) {
        String type = event.getEventType().getName();
        switch (type) {
            case "jdk.ObjectAllocationSample" -> add(event, MetricId.ALLOC_BYTES, event.getLong("weight"));
            case "jdk.ExecutionSample" -> {
                cpuSamples++;
                add(event, MetricId.CPU_SAMPLES_SHARE, 1);
            }
            case "jdk.JavaMonitorEnter" -> add(event, MetricId.MONITOR_BLOCKED_NANOS, nanos(event));
            case "jdk.JavaMonitorWait" -> add(event, MetricId.MONITOR_WAIT_NANOS, nanos(event));
            case "jdk.ThreadPark" -> add(event, MetricId.PARK_NANOS, nanos(event));
            case "jdk.SocketRead" -> addSocketIo(event, "bytesRead");
            case "jdk.SocketWrite" -> addSocketIo(event, "bytesWritten");
            case "jdk.FileRead" -> addFileIo(event, "bytesRead");
            case "jdk.FileWrite" -> addFileIo(event, "bytesWritten");
            case "jdk.JavaExceptionThrow" -> add(event, MetricId.EXCEPTIONS, 1);
            case "jdk.GarbageCollection" -> {
                addToTotal(MetricId.GC_COUNT, 1);
                addToTotal(
                        MetricId.GC_PAUSE_NANOS,
                        event.getDuration("sumOfPauses").toNanos());
            }
            case "jdk.VirtualThreadPinned" -> {
                var stack = summarize(event);
                add(stack, MetricId.VT_PINNED_COUNT, 1);
                add(stack, MetricId.VT_PINNED_NANOS, nanos(event));
            }
            default -> throw new IllegalStateException("metric event without a rule: " + type);
        }
    }

    /** Replaces the global total of {@code metric} with one measured exactly elsewhere. */
    void replaceTotal(MetricId metric, double total) {
        totals.put(metric, total);
    }

    /** Totals divided by {@code divisor} (iterations or seconds); CPU shares divided by all samples. */
    MetricSnapshot snapshot(RecordingMeta meta, double divisor) {
        var globals = new EnumMap<MetricId, Double>(MetricId.class);
        for (MetricId metric : MetricId.values()) {
            if (metric.hasGlobal() && !meta.unmeasured().containsKey(metric)) {
                globals.put(metric, totals.getOrDefault(metric, 0.0) / divisor);
            }
        }

        var byFrame = new EnumMap<MetricId, Map<FrameKey, Double>>(MetricId.class);
        totalsByFrame.forEach((metric, frames) -> {
            double frameDivisor = metric == MetricId.CPU_SAMPLES_SHARE ? cpuSamples : divisor;
            var values = new HashMap<FrameKey, Double>();
            frames.forEach((frame, total) -> values.put(frame, total / frameDivisor));
            byFrame.put(metric, values);
        });

        var leaves = new EnumMap<MetricId, Map<FrameKey, FrameKey>>(MetricId.class);
        totalsByFrameAndLeaf.forEach((metric, frames) -> {
            var dominantLeaves = new HashMap<FrameKey, FrameKey>();
            frames.forEach((frame, byLeaf) -> largest(byLeaf).ifPresent(leaf -> dominantLeaves.put(frame, leaf)));
            leaves.put(metric, dominantLeaves);
        });

        return new MetricSnapshot(meta, globals, byFrame, leaves, callersByFrame);
    }

    // ---------------------------------------------------------------- adding up

    private void addSocketIo(RecordedEvent event, String bytesField) {
        var stack = summarize(event);
        add(stack, MetricId.SOCKET_OPS, 1);
        add(stack, MetricId.SOCKET_BYTES, Math.max(0, event.getLong(bytesField)));
    }

    private void addFileIo(RecordedEvent event, String bytesField) {
        var stack = summarize(event);
        if (stack.classLoading()) {
            return;
        }
        add(stack, MetricId.FILE_OPS, 1);
        add(stack, MetricId.FILE_BYTES, Math.max(0, event.getLong(bytesField)));
    }

    private void add(RecordedEvent event, MetricId metric, double value) {
        add(summarize(event), metric, value);
    }

    private void add(StackSummary stack, MetricId metric, double value) {
        boolean countsGlobally = stack.inApplication() || metric.scope() == MetricId.Scope.ALL_THREADS;
        if (metric.hasGlobal() && countsGlobally) {
            addToTotal(metric, value);
        }
        if (!stack.inApplication()) {
            return;
        }
        FrameKey frame = stack.appFrame();
        totalsByFrame.computeIfAbsent(metric, m -> new HashMap<>()).merge(frame, value, Double::sum);
        if (stack.leaf() != null) {
            totalsByFrameAndLeaf
                    .computeIfAbsent(metric, m -> new HashMap<>())
                    .computeIfAbsent(frame, f -> new HashMap<>())
                    .merge(stack.leaf(), value, Double::sum);
        }
        if (!stack.appCallers().isEmpty()) {
            callersByFrame.computeIfAbsent(frame, f -> new LinkedHashSet<>()).addAll(stack.appCallers());
        }
    }

    private void addToTotal(MetricId metric, double value) {
        totals.merge(metric, value, Double::sum);
    }

    // ---------------------------------------------------------------- stacks

    /** Walks the stack from the top: the leaf, the first application frame, then its callers. */
    private StackSummary summarize(RecordedEvent event) {
        var stack = event.getStackTrace();
        if (stack == null) {
            return StackSummary.NONE;
        }
        FrameKey leaf = null;
        FrameKey appFrame = null;
        var appCallers = new ArrayList<FrameKey>();
        boolean classLoading = false;
        for (RecordedFrame frame : stack.getFrames()) {
            var method = frame.getMethod();
            if (method == null || method.getType() == null) {
                continue;
            }
            var key = FrameKey.of(method);
            if (leaf == null && !key.className().startsWith(JFR_EVENT_CLASSES)) {
                leaf = key;
            }
            classLoading |= isClassLoading(key);
            boolean application = !method.isHidden() && appPackages.contains(key.className());
            if (!application) {
                continue;
            }
            if (appFrame == null) {
                appFrame = key;
            } else if (!key.equals(appFrame)) {
                appCallers.add(key);
            }
        }
        return new StackSummary(appFrame, leaf, appCallers, classLoading);
    }

    /** The method the JVM calls to load a class, whatever the class loader. */
    private static boolean isClassLoading(FrameKey frame) {
        return frame.className().equals("java.lang.ClassLoader")
                && frame.methodName().equals("loadClass");
    }

    /** The key with the largest value; ties go to the smallest key, so the result is stable. */
    private static Optional<FrameKey> largest(Map<FrameKey, Double> values) {
        return values.entrySet().stream()
                .max(Map.Entry.<FrameKey, Double>comparingByValue()
                        .thenComparing(Map.Entry::getKey, Comparator.reverseOrder()))
                .map(Map.Entry::getKey);
    }

    private static double nanos(RecordedEvent event) {
        return event.getDuration().toNanos();
    }
}
