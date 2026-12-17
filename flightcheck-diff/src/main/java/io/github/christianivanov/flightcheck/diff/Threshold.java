package io.github.christianivanov.flightcheck.diff;

/**
 * When a change in a metric is large enough to matter, whatever the statistics say.
 *
 * <p>A change counts when it moves the median by at least {@code floor} in absolute terms and by
 * at least {@code relative} in relative terms, or, if {@code absoluteTrigger} is set, by at least
 * that much in absolute terms whatever the relative change. The trigger exists for counts such as
 * queries: going from 20 to 21 queries per request is only +5 %, but it is one more query on every
 * request.
 *
 * @param relative        minimum relative change of the median, 0.10 for 10 %
 * @param floor           minimum absolute change of the median, in the metric's unit per iteration
 * @param absoluteTrigger absolute change that counts on its own; {@code NaN} for none
 * @param reliability     how far the metric can be trusted
 */
public record Threshold(double relative, double floor, double absoluteTrigger, Reliability reliability) {

    public Threshold {
        if (relative < 0 || floor < 0) {
            throw new IllegalArgumentException("relative and floor must not be negative");
        }
    }

    static Threshold of(double relative, double floor, Reliability reliability) {
        return new Threshold(relative, floor, Double.NaN, reliability);
    }

    /** Whether a change of {@link #absoluteTrigger()} counts on its own for this metric. */
    boolean hasAbsoluteTrigger() {
        return !Double.isNaN(absoluteTrigger);
    }

    /** Whether moving the median from {@code base} to {@code head} is a change worth testing. */
    boolean isMaterial(double base, double head) {
        double delta = Math.abs(head - base);
        if (hasAbsoluteTrigger() && delta >= absoluteTrigger) {
            return true;
        }
        if (delta < floor || delta == 0) {
            return false;
        }
        return base == 0 || delta / Math.abs(base) >= relative;
    }
}
