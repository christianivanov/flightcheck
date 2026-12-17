package io.github.christianivanov.flightcheck.diff;

/** How much a metric can be trusted on a noisy CI runner; caps the severity of its findings. */
public enum Reliability {
    /** Driven by the code alone: allocation, I/O operations, exceptions, pinning events. */
    HIGH,
    /** Depends on timing, but large shifts are real: lock contention, GC count. */
    MEDIUM,
    /** Mostly timing and sampling: CPU share, GC pauses. */
    LOW
}
