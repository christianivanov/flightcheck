package io.github.christianivanov.flightcheck.report;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.christianivanov.flightcheck.diff.Comparison;
import io.github.christianivanov.flightcheck.diff.DiffConfig;
import io.github.christianivanov.flightcheck.diff.ScenarioComparison;
import io.github.christianivanov.flightcheck.diff.Severity;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ExitCodeTest {

    @Test
    void failsOnARegressionAtOrAboveTheLevel() {
        assertThat(ExitCode.of(Fixtures.mixed(), Optional.of(Severity.CRITICAL)))
                .isEqualTo(ExitCode.REGRESSION);
        assertThat(ExitCode.of(Fixtures.mixed(), Optional.of(Severity.WARNING))).isEqualTo(ExitCode.REGRESSION);
    }

    @Test
    void insufficientDataWhenNothingFailsButAScenarioCouldNotBeCompared() {
        assertThat(ExitCode.of(Fixtures.mixed(), Optional.empty())).isEqualTo(ExitCode.INSUFFICIENT_DATA);
    }

    @Test
    void okWhenClean() {
        assertThat(ExitCode.of(Fixtures.clean(), Optional.of(Severity.INFO))).isEqualTo(ExitCode.OK);
    }

    @Test
    void verdictFollowsTheWorstRegression() {
        assertThat(Verdict.of(Fixtures.mixed())).isEqualTo(Verdict.FAIL);
        assertThat(Verdict.of(Fixtures.clean())).isEqualTo(Verdict.PASS);
        var empty = new Comparison(List.<ScenarioComparison>of(), DiffConfig.defaults());
        assertThat(Verdict.of(empty)).isEqualTo(Verdict.PASS);
    }
}
