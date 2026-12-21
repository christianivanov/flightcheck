package io.github.christianivanov.flightcheck.cli;

import java.util.ArrayList;
import java.util.List;

/**
 * The order in which {@code flightcheck run} records the two sides.
 *
 * <p>Base and head take turns, and each round starts with the side the previous round ended with:
 * base, head, head, base, base, head... Anything that drifts while the job runs, a runner warming
 * up or a noisy neighbour going away, then lands on both sides alike, instead of always favouring
 * whichever side goes first.
 *
 * @param runsPerSide how many times each side is recorded
 */
record RunSchedule(int runsPerSide) {

    enum Side {
        BASE("base"),
        HEAD("head");

        private final String label;

        Side(String label) {
            this.label = label;
        }

        /** The side's directory name, and the value of {@code FLIGHTCHECK_LABEL} for its runs. */
        String label() {
            return label;
        }
    }

    /** One execution of the test command: the {@code number}-th run of {@code side}. */
    record Run(Side side, int number) {}

    List<Run> runs() {
        var runs = new ArrayList<Run>();
        for (int round = 1; round <= runsPerSide; round++) {
            boolean baseFirst = round % 2 == 1;
            Side first = baseFirst ? Side.BASE : Side.HEAD;
            Side second = baseFirst ? Side.HEAD : Side.BASE;
            runs.add(new Run(first, round));
            runs.add(new Run(second, round));
        }
        return runs;
    }
}
