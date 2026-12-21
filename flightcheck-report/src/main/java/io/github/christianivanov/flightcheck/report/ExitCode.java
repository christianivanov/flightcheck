package io.github.christianivanov.flightcheck.report;

import io.github.christianivanov.flightcheck.diff.Comparison;
import io.github.christianivanov.flightcheck.diff.Severity;
import java.util.Optional;

/** Process exit codes of {@code flightcheck compare} and {@code flightcheck run}, as documented in the README. */
public final class ExitCode {

    /** Nothing at or above the failure level. */
    public static final int OK = 0;
    /** A regression at or above the failure level. */
    public static final int REGRESSION = 1;
    /** Invalid usage. */
    public static final int USAGE = 2;
    /** Some scenario had too few runs to compare, and nothing else failed. */
    public static final int INSUFFICIENT_DATA = 3;
    /** Something went wrong: an unreadable recording, a missing file. Never confused with a regression. */
    public static final int ERROR = 4;

    private ExitCode() {}

    /**
     * @param failOn lowest severity that fails the build; empty to never fail on regressions
     */
    public static int of(Comparison comparison, Optional<Severity> failOn) {
        boolean failing = failOn.isPresent()
                && comparison.regressions().stream()
                        .anyMatch(finding -> finding.severity().atLeast(failOn.get()));
        if (failing) {
            return REGRESSION;
        }
        return comparison.hasInsufficientData() ? INSUFFICIENT_DATA : OK;
    }
}
