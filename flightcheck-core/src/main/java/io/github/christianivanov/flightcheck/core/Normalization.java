package io.github.christianivanov.flightcheck.core;

/** What the metric values of a snapshot are divided by. */
public enum Normalization {
    /** Divided by the number of {@code flightcheck.Iteration} events. */
    PER_ITERATION,
    /**
     * Divided by the recording's duration in seconds, because it has no iteration markers. Only
     * comparable when both sides ran the same load for the same time.
     */
    PER_SECOND
}
