package io.github.christianivanov.flightcheck.core;

import java.util.Optional;

/** Why a snapshot has no value for a metric, which is not the same as a value of zero. */
public enum Unmeasured {

    /** The recording's settings disabled every JFR event the metric is computed from. */
    NOT_RECORDED("not recorded, so not compared"),

    /**
     * The JDK stamped the metric's events with a time that cannot be right (JDK 25 and 26 do this
     * to every {@code jdk.JavaExceptionThrow}), so they cannot be told apart per test. They are
     * compared across all tests together instead, in a snapshot normalized
     * {@link Normalization#PER_RUN}.
     */
    NOT_PER_TEST(null),

    /** In the all-tests snapshot: the metric is compared test by test instead. */
    COMPARED_PER_TEST(null),

    /**
     * In a recorded test suite: garbage collections. A collection happens in whichever test fills
     * up the heap, mostly with what earlier tests allocated, so it says nothing about the test it
     * lands in. What each test allocates is compared instead.
     */
    CAUSED_BY_EARLIER_TESTS(null);

    private final String warning;

    Unmeasured(String warning) {
        this.warning = warning;
    }

    /** What a report should say about the metrics missing for this reason, if anything. */
    public Optional<String> warning() {
        return Optional.ofNullable(warning);
    }
}
