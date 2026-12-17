package io.github.christianivanov.flightcheck.core;

/** What the metric values of a snapshot are divided by. */
public enum Normalization {
    /**
     * Divided by the number of executions: {@code flightcheck.Iteration} events for a scenario,
     * {@code flightcheck.Test} events for a test.
     */
    PER_ITERATION,
    /**
     * Divided by the recording's duration in seconds, because it has no iteration markers. Only
     * comparable when both sides ran the same load for the same time.
     */
    PER_SECOND,
    /**
     * Not divided: totals across all the tests of a run, for metrics that cannot be told apart
     * per test (see {@link Unmeasured#NOT_PER_TEST}). A pull request that adds tests can raise
     * them too.
     */
    PER_RUN
}
