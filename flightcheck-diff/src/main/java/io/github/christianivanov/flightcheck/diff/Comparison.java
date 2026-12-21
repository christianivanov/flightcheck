package io.github.christianivanov.flightcheck.diff;

import java.util.List;
import java.util.Optional;

/** The outcome of comparing every scenario, ordered by scenario name. */
public record Comparison(List<ScenarioComparison> scenarios, DiffConfig config) {

    public Comparison {
        scenarios = List.copyOf(scenarios);
    }

    public List<Finding> findings() {
        return scenarios.stream().flatMap(s -> s.findings().stream()).toList();
    }

    public List<Finding> regressions() {
        return findings().stream()
                .filter(f -> f.kind() == Finding.Kind.REGRESSION)
                .toList();
    }

    public List<Finding> improvements() {
        return findings().stream()
                .filter(f -> f.kind() == Finding.Kind.IMPROVEMENT)
                .toList();
    }

    /** The most severe regression, if there is one. */
    public Optional<Severity> worstSeverity() {
        return regressions().stream().map(Finding::severity).max(Enum::compareTo);
    }

    /** Whether some scenario lacked the runs to be compared. */
    public boolean hasInsufficientData() {
        return scenarios.stream().anyMatch(s -> s.status() == ScenarioComparison.Status.INSUFFICIENT_DATA);
    }
}
