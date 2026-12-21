package io.github.christianivanov.flightcheck.report;

import io.github.christianivanov.flightcheck.diff.Comparison;
import io.github.christianivanov.flightcheck.diff.Severity;

/** The one-word outcome at the top of a report. */
public enum Verdict {
    /** No regression above {@link Severity#INFO}. */
    PASS("✅", "no regressions"),
    /** Warnings, but nothing critical. */
    WARN("⚠️", "regressions to look at"),
    /** At least one critical regression. */
    FAIL("❌", "critical regressions");

    private final String emoji;
    private final String description;

    Verdict(String emoji, String description) {
        this.emoji = emoji;
        this.description = description;
    }

    public static Verdict of(Comparison comparison) {
        return comparison
                .worstSeverity()
                .map(severity -> switch (severity) {
                    case CRITICAL -> FAIL;
                    case WARNING -> WARN;
                    case INFO -> PASS;
                })
                .orElse(PASS);
    }

    public String emoji() {
        return emoji;
    }

    public String description() {
        return description;
    }
}
