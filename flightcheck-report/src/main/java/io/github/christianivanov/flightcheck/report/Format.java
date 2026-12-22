package io.github.christianivanov.flightcheck.report;

import io.github.christianivanov.flightcheck.attrib.Attribution;
import io.github.christianivanov.flightcheck.attrib.AttributionKind;
import io.github.christianivanov.flightcheck.core.FrameKey;
import io.github.christianivanov.flightcheck.diff.Comparison;
import io.github.christianivanov.flightcheck.diff.Finding;
import io.github.christianivanov.flightcheck.diff.Reliability;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

/** Text shared by the report formats and the question put to the LLM. */
public final class Format {

    private Format() {}

    /** {@code +950 %}, {@code −75 %}, or {@code new} when the base was zero. */
    public static String relativeChange(Finding finding) {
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

    public static String value(Finding finding, double value) {
        return finding.metric().unit().format(value);
    }

    static String values(Finding finding, List<Double> values) {
        return values.stream().map(v -> value(finding, v)).collect(Collectors.joining(", "));
    }

    public static String where(Finding finding) {
        return finding.frame().map(FrameKey::displayName).orElse("whole scenario");
    }

    static String probability(double p) {
        return p >= 0.001 ? String.format(Locale.ROOT, "%.4f", p) : String.format(Locale.ROOT, "%.1e", p);
    }

    /**
     * How far to trust a finding: the reliability of its metric, one level lower when nothing the
     * pull request changed is on its stacks.
     */
    static Reliability confidence(Finding finding, Comparison comparison, Optional<Attribution> attribution) {
        Reliability reliability =
                comparison.config().threshold(finding.metric()).reliability();
        boolean unattributed =
                attribution.map(a -> a.kind() == AttributionKind.UNATTRIBUTED).orElse(false);
        if (!unattributed) {
            return reliability;
        }
        return reliability == Reliability.HIGH ? Reliability.MEDIUM : Reliability.LOW;
    }

    /** {@code changed here}, {@code via OrderController.list}, {@code not in this diff}. */
    public static String attribution(Attribution attribution) {
        return switch (attribution.kind()) {
            case DIRECT -> "changed here";
            case CALLEE -> "called by changed `" + attribution.changedMethods().getFirst() + "`";
            case UNATTRIBUTED -> "not in this diff";
        };
    }

    static String plural(long count, String singular) {
        return count + " " + (count == 1 ? singular : singular + "s");
    }
}
