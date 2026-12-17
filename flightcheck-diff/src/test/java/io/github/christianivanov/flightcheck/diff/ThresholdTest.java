package io.github.christianivanov.flightcheck.diff;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.christianivanov.flightcheck.core.MetricId;
import org.junit.jupiter.api.Test;

class ThresholdTest {

    private final DiffConfig config = DiffConfig.defaults();

    @Test
    void allocationNeedsTenPercentAndHalfAKibibyte() {
        var t = config.threshold(MetricId.ALLOC_BYTES);

        assertThat(t.isMaterial(100_000, 115_000)).isTrue();
        assertThat(t.isMaterial(100_000, 105_000)).as("5 %").isFalse();
        assertThat(t.isMaterial(2, 8)).as("+300 % of 2 bytes").isFalse();
    }

    @Test
    void oneMoreQueryPerIterationCountsEvenWhenSmallInRelativeTerms() {
        var t = config.threshold(MetricId.SOCKET_OPS);

        assertThat(t.isMaterial(20, 21)).isTrue();
        assertThat(t.isMaterial(20, 20.5)).isFalse();
    }

    @Test
    void anyNewExceptionCountsAboveOnePerHundredIterations() {
        var t = config.threshold(MetricId.EXCEPTIONS);

        assertThat(t.isMaterial(0, 0.02)).isTrue();
        assertThat(t.isMaterial(0, 0.001)).isFalse();
    }

    @Test
    void noChangeIsNeverMaterial() {
        assertThat(config.threshold(MetricId.EXCEPTIONS).isMaterial(0, 0)).isFalse();
    }
}
