package io.github.christianivanov.flightcheck.core;

import java.util.List;

/**
 * The metrics flightcheck extracts from a recording. Unless stated otherwise a value is a total
 * divided by the number of iterations (or by seconds when the recording has no iteration markers).
 */
public enum MetricId {
    /**
     * Bytes allocated, estimated from the weights of {@code jdk.ObjectAllocationSample}. The JVM
     * samples about once per TLAB refill, so the resolution is roughly the TLAB size divided by
     * the number of iterations: run enough iterations to allocate many megabytes in total.
     */
    ALLOC_BYTES("Allocated", Unit.BYTES, Scope.ALL_THREADS, "jdk.ObjectAllocationSample"),
    /** Share of CPU samples whose application frame is the given method. Per frame only. */
    CPU_SAMPLES_SHARE("CPU share", Unit.RATIO, Scope.ALL_THREADS, "jdk.ExecutionSample"),
    /** Time blocked entering a contended {@code synchronized} block. */
    MONITOR_BLOCKED_NANOS("Monitor blocked", Unit.NANOS, Scope.APPLICATION_STACKS, "jdk.JavaMonitorEnter"),
    /** Time spent in {@code Object.wait}. */
    MONITOR_WAIT_NANOS("Monitor wait", Unit.NANOS, Scope.APPLICATION_STACKS, "jdk.JavaMonitorWait"),
    /** Time parked, which covers {@code java.util.concurrent} locks and queues. */
    PARK_NANOS("Parked", Unit.NANOS, Scope.APPLICATION_STACKS, "jdk.ThreadPark"),
    SOCKET_OPS("Socket ops", Unit.COUNT, Scope.ALL_THREADS, "jdk.SocketRead", "jdk.SocketWrite"),
    SOCKET_BYTES("Socket bytes", Unit.BYTES, Scope.ALL_THREADS, "jdk.SocketRead", "jdk.SocketWrite"),
    FILE_OPS("File ops", Unit.COUNT, Scope.ALL_THREADS, "jdk.FileRead", "jdk.FileWrite"),
    FILE_BYTES("File bytes", Unit.BYTES, Scope.ALL_THREADS, "jdk.FileRead", "jdk.FileWrite"),
    EXCEPTIONS("Exceptions", Unit.COUNT, Scope.ALL_THREADS, "jdk.JavaExceptionThrow"),
    /** Garbage collections. Global only: a collection has no meaningful stack. */
    GC_COUNT("GCs", Unit.COUNT, Scope.GLOBAL_ONLY, "jdk.GarbageCollection"),
    GC_PAUSE_NANOS("GC pause", Unit.NANOS, Scope.GLOBAL_ONLY, "jdk.GarbageCollection"),
    VT_PINNED_COUNT("VT pinned", Unit.COUNT, Scope.ALL_THREADS, "jdk.VirtualThreadPinned"),
    VT_PINNED_NANOS("VT pinned time", Unit.NANOS, Scope.ALL_THREADS, "jdk.VirtualThreadPinned");

    /** Which events contribute to the global value of a metric. */
    public enum Scope {
        /** Every event in the measured window. */
        ALL_THREADS,
        /**
         * Only events whose stack goes through application code. Idle pool threads wait and park
         * all the time, and would otherwise drown the signal.
         */
        APPLICATION_STACKS,
        /** No per-frame values. */
        GLOBAL_ONLY
    }

    private final String label;
    private final Unit unit;
    private final Scope scope;
    private final List<String> sourceEvents;

    MetricId(String label, Unit unit, Scope scope, String... sourceEvents) {
        this.label = label;
        this.unit = unit;
        this.scope = scope;
        this.sourceEvents = List.of(sourceEvents);
    }

    /** Short name for reports, for example {@code Socket ops}. */
    public String label() {
        return label;
    }

    public Unit unit() {
        return unit;
    }

    public Scope scope() {
        return scope;
    }

    /** JFR events this metric is computed from. */
    public List<String> sourceEvents() {
        return sourceEvents;
    }

    /** Whether the metric has a global, whole-recording value. */
    public boolean hasGlobal() {
        return this != CPU_SAMPLES_SHARE;
    }

    /** Whether the metric is broken down by application frame. */
    public boolean hasFrames() {
        return scope != Scope.GLOBAL_ONLY;
    }
}
