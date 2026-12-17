package io.github.christianivanov.flightcheck.report;

import io.github.christianivanov.flightcheck.core.FrameKey;
import io.github.christianivanov.flightcheck.diff.Finding;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** Text shared by the report formats. */
final class Format {

    private Format() {
    }

    /** {@code +950 %}, {@code −75 %}, or {@code new} when the base was zero. */
    static String relativeChange(Finding finding) {
        double relative = finding.relativeDelta();
        if (Double.isInfinite(relative)) {
            return "new";
        }
        double percent = relative * 100;
        String digits = Math.abs(percent) >= 10
                ? String.format(Locale.ROOT, "%.0f", Math.abs(percent))
                : String.format(Locale.ROOT, "%.1f", Math.abs(percent));
        return (percent >= 0 ? "+" : "−") + digits + " %";
    }

    static String value(Finding finding, double value) {
        return finding.metric().unit().format(value);
    }

    static String values(Finding finding, List<Double> values) {
        return values.stream().map(v -> value(finding, v)).collect(Collectors.joining(", "));
    }

    static String where(Finding finding) {
        return finding.frame().map(FrameKey::displayName).orElse("whole scenario");
    }

    static String probability(double p) {
        return p >= 0.001 ? String.format(Locale.ROOT, "%.4f", p) : String.format(Locale.ROOT, "%.1e", p);
    }

    static String plural(long count, String singular) {
        return count + " " + (count == 1 ? singular : singular + "s");
    }
}
