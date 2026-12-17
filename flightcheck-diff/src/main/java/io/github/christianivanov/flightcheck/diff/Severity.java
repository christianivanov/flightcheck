package io.github.christianivanov.flightcheck.diff;

/** How bad a regression is. Ordered from least to most severe. */
public enum Severity {
    INFO,
    WARNING,
    CRITICAL;

    public boolean atLeast(Severity other) {
        return compareTo(other) >= 0;
    }
}
