package io.github.christianivanov.flightcheck.diff;

import io.github.christianivanov.flightcheck.core.FrameKey;
import io.github.christianivanov.flightcheck.core.MetricId;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * A metric that changed between base and head, significantly and materially.
 *
 * @param id            stable identifier within a report: {@code F1}, {@code F2}, ...
 * @param scenario      scenario the change was measured in
 * @param kind          regression or improvement
 * @param severity      how bad it is; always {@link Severity#INFO} for improvements
 * @param metric        what changed
 * @param frame         application frame the change is attributed to; empty for a whole-scenario value
 * @param leaf          the leaf frame that carried most of the head value, if known
 * @param callers       application frames seen calling {@code frame}, on either side
 * @param baseValues    per-run values on the base side
 * @param headValues    per-run values on the head side
 * @param baseMedian    median of {@code baseValues}
 * @param headMedian    median of {@code headValues}
 * @param pValue        two-sided Mann–Whitney U p-value
 * @param qValue        Benjamini–Hochberg adjusted p-value
 */
public record Finding(
        String id,
        String scenario,
        Kind kind,
        Severity severity,
        MetricId metric,
        Optional<FrameKey> frame,
        Optional<FrameKey> leaf,
        Set<FrameKey> callers,
        List<Double> baseValues,
        List<Double> headValues,
        double baseMedian,
        double headMedian,
        double pValue,
        double qValue) {

    public enum Kind {
        REGRESSION,
        IMPROVEMENT
    }

    public Finding {
        callers = Set.copyOf(callers);
        baseValues = List.copyOf(baseValues);
        headValues = List.copyOf(headValues);
    }

    /** Head median minus base median. */
    public double absoluteDelta() {
        return headMedian - baseMedian;
    }

    /** Relative change of the median; positive infinity when the base median is zero. */
    public double relativeDelta() {
        return baseMedian == 0 ? Double.POSITIVE_INFINITY : absoluteDelta() / Math.abs(baseMedian);
    }

    Finding withId(String newId) {
        return new Finding(
                newId,
                scenario,
                kind,
                severity,
                metric,
                frame,
                leaf,
                callers,
                baseValues,
                headValues,
                baseMedian,
                headMedian,
                pValue,
                qValue);
    }
}
