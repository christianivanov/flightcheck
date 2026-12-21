package io.github.christianivanov.flightcheck.diff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Reference values computed independently, by enumerating every permutation in Python. */
class StatisticsTest {

    @Test
    void completelySeparatedFiveVersusFiveGivesTheSmallestPossibleP() {
        var result = Statistics.mannWhitney(new double[] {1, 2, 3, 4, 5}, new double[] {6, 7, 8, 9, 10});

        assertThat(result.u()).isEqualTo(0);
        assertThat(result.p()).isCloseTo(2.0 / 252, within(1e-12));
    }

    @Test
    void textbookExampleWithUnequalSizes() {
        var result = Statistics.mannWhitney(new double[] {19, 22, 16, 29, 24}, new double[] {20, 11, 17, 12});

        assertThat(result.u()).isEqualTo(17);
        assertThat(result.p()).isCloseTo(0.1111111111, within(1e-9));
    }

    @Test
    void exactWithTies() {
        var result = Statistics.mannWhitney(new double[] {1, 2, 2, 3, 3}, new double[] {2, 3, 3, 4, 4});

        assertThat(result.u()).isEqualTo(5);
        assertThat(result.p()).isCloseTo(0.1904761905, within(1e-9));
    }

    @Test
    void identicalConstantSamplesAreNotDifferent() {
        assertThat(Statistics.mannWhitney(new double[] {7, 7, 7}, new double[] {7, 7, 7})
                        .p())
                .isEqualTo(1.0);
    }

    @Test
    void deterministicCountsThatDifferAreAsSignificantAsFiveRunsAllow() {
        // Socket ops per iteration: identical within each side, as near-deterministic counts are.
        var result = Statistics.mannWhitney(new double[] {21, 21, 21, 21, 21}, new double[] {2, 2, 2, 2, 2});

        assertThat(result.p()).isCloseTo(2.0 / 252, within(1e-12));
    }

    @Test
    void largeSamplesUseTheNormalApproximation() {
        double[] a = IntStream.range(0, 40).asDoubleStream().toArray();
        double[] b = IntStream.range(0, 40).asDoubleStream().map(x -> x + 7.5).toArray();

        var result = Statistics.mannWhitney(a, b);

        assertThat(result.u()).isEqualTo(528);
        assertThat(result.p()).isCloseTo(0.008988007122138854, within(1e-6));
    }

    @Test
    void benjaminiHochbergAdjustsInInputOrder() {
        double[] q = Statistics.benjaminiHochberg(new double[] {0.01, 0.04, 0.03, 0.005});

        assertThat(q).containsExactly(new double[] {0.02, 0.04, 0.04, 0.02}, within(1e-12));
    }

    @Test
    void benjaminiHochbergOfNothingIsNothing() {
        assertThat(Statistics.benjaminiHochberg(new double[0])).isEmpty();
    }

    @Test
    void smallestPossiblePValues() {
        assertThat(Statistics.smallestPossibleP(3, 3)).isCloseTo(0.1, within(1e-12));
        assertThat(Statistics.smallestPossibleP(4, 4)).isCloseTo(2.0 / 70, within(1e-12));
        assertThat(Statistics.smallestPossibleP(5, 5)).isCloseTo(2.0 / 252, within(1e-12));
        assertThat(Statistics.smallestPossibleP(5, 4)).isCloseTo(2.0 / 126, within(1e-12));
    }

    @Test
    void medians() {
        assertThat(Statistics.median(new double[] {3, 1, 2})).isEqualTo(2);
        assertThat(Statistics.median(new double[] {4, 1, 3, 2})).isEqualTo(2.5);
    }

    @Test
    void normalCdf() {
        assertThat(Statistics.standardNormalCdf(0)).isCloseTo(0.5, within(1e-7));
        assertThat(Statistics.standardNormalCdf(1.959964)).isCloseTo(0.975, within(1e-6));
        assertThat(Statistics.standardNormalCdf(-1.959964)).isCloseTo(0.025, within(1e-6));
    }
}
