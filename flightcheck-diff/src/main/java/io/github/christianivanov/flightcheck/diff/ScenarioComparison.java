package io.github.christianivanov.flightcheck.diff;

import java.util.List;

/**
 * The outcome for one scenario.
 *
 * @param scenario  scenario name, {@code Class.step}
 * @param status    whether it could be compared
 * @param baseRuns  recordings on the base side
 * @param headRuns  recordings on the head side
 * @param findings  regressions and improvements, most severe first
 * @param warnings  conditions that weaken the comparison, in plain words
 */
public record ScenarioComparison(
        String scenario, Status status, int baseRuns, int headRuns, List<Finding> findings, List<String> warnings) {

    public enum Status {
        COMPARED,
        /** Only on the head side: a scenario the pull request added. */
        ADDED,
        /** Only on the base side: a scenario the pull request removed or renamed. */
        REMOVED,
        /** Too few runs on a side to tell anything apart. */
        INSUFFICIENT_DATA
    }

    public ScenarioComparison {
        findings = List.copyOf(findings);
        warnings = List.copyOf(warnings);
    }
}
