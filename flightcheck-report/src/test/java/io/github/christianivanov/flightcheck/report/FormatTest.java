package io.github.christianivanov.flightcheck.report;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.christianivanov.flightcheck.core.MetricId;
import io.github.christianivanov.flightcheck.diff.Finding;
import io.github.christianivanov.flightcheck.diff.Severity;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class FormatTest {

    @Test
    void relativeChanges() {
        assertThat(Format.relativeChange(finding(4, 42))).isEqualTo("+950 %");
        assertThat(Format.relativeChange(finding(80, 20))).isEqualTo("−75 %");
        assertThat(Format.relativeChange(finding(100, 105.5))).isEqualTo("+5.5 %");
        assertThat(Format.relativeChange(finding(0, 3))).isEqualTo("new");
    }

    @Test
    void newFromZeroIsNullInJson() {
        assertThat(JsonReport.render(
                        new io.github.christianivanov.flightcheck.diff.Comparison(
                                List.of(new io.github.christianivanov.flightcheck.diff.ScenarioComparison(
                                        "S.s",
                                        io.github.christianivanov.flightcheck.diff.ScenarioComparison.Status.COMPARED,
                                        5,
                                        5,
                                        List.of(finding(0, 3)),
                                        List.of())),
                                io.github.christianivanov.flightcheck.diff.DiffConfig.defaults()),
                        java.util.Map.of(),
                        Fixtures.CONTEXT,
                        Optional.empty()))
                .contains("\"relativeDelta\": null");
    }

    private static Finding finding(double base, double head) {
        return new Finding(
                "F1",
                "S.s",
                Finding.Kind.REGRESSION,
                Severity.WARNING,
                MetricId.EXCEPTIONS,
                Optional.empty(),
                Optional.empty(),
                Set.of(),
                List.of(base),
                List.of(head),
                base,
                head,
                0.01,
                0.01);
    }
}
