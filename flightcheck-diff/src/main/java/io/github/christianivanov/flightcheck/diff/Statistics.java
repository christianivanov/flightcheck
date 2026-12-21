package io.github.christianivanov.flightcheck.diff;

import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.stream.IntStream;

/**
 * The statistics flightcheck needs, written on the JDK alone.
 *
 * <p>Ranks are stored <em>doubled</em> throughout. Tied values share the average of their ranks,
 * which can be a half (two values tied for ranks 2 and 3 both get 2.5); doubling turns every rank
 * into a whole number (5), so sums of ranks can be counted exactly with integers.
 */
final class Statistics {

    /** Up to this many runs in total, p-values are exact; beyond, the normal approximation is used. */
    private static final int EXACT_LIMIT = 60;

    private Statistics() {}

    /**
     * Result of a Mann–Whitney U test.
     *
     * @param u how many (a, b) pairs have a &gt; b, a tie counting as half a pair
     * @param p two-sided p-value
     */
    record MannWhitney(double u, double p) {}

    /**
     * Two-sided Mann–Whitney U test: do values in {@code a} tend to be larger or smaller than
     * values in {@code b}? It compares ranks rather than values, so it assumes no distribution and
     * one outlier run cannot dominate it.
     */
    static MannWhitney mannWhitney(double[] a, double[] b) {
        if (a.length == 0 || b.length == 0) {
            throw new IllegalArgumentException("both samples need at least one value");
        }
        double[] pooled = concat(a, b);
        int[] doubledRanks = doubledRanks(pooled);

        long doubledRankSumOfA = Arrays.stream(doubledRanks, 0, a.length).sum();
        double u = doubledRankSumOfA / 2.0 - a.length * (a.length + 1) / 2.0;

        double p = pooled.length <= EXACT_LIMIT
                ? exactPValue(doubledRanks, a.length, doubledRankSumOfA)
                : normalApproximationPValue(doubledRanks, a.length, b.length, u);
        return new MannWhitney(u, Math.min(1.0, p));
    }

    /**
     * Exact two-sided p-value. Under the null hypothesis every way of choosing which
     * {@code groupSize} of the pooled ranks belong to the first group is equally likely; the
     * p-value is the share of those choices whose rank sum lies at least as far from the mean as
     * the observed one.
     *
     * <p>Listing every choice is fine for 5 + 5 runs (252 choices) but not for 30 + 30 (about
     * 10<sup>17</sup>), so {@link #countChoicesByRankSum} counts them per rank sum instead.
     */
    private static double exactPValue(int[] doubledRanks, int groupSize, long observedSum) {
        long[] choicesBySum = countChoicesByRankSum(doubledRanks, groupSize);
        double meanSum = groupSize * (doubledRanks.length + 1.0); // doubled, like the ranks
        double observedDistance = Math.abs(observedSum - meanSum);

        long allChoices = 0;
        long atLeastAsExtreme = 0;
        for (int sum = 0; sum < choicesBySum.length; sum++) {
            allChoices += choicesBySum[sum];
            if (Math.abs(sum - meanSum) >= observedDistance) {
                atLeastAsExtreme += choicesBySum[sum];
            }
        }
        return (double) atLeastAsExtreme / allChoices;
    }

    /**
     * For each possible total, the number of ways to choose {@code groupSize} of the ranks that
     * add up to it.
     *
     * <p>This is subset-sum counting. The ranks are taken one at a time; a choice of {@code size}
     * ranks adding up to {@code sum} either leaves the new rank out (already counted) or takes it,
     * completing a choice of {@code size - 1} ranks that added up to {@code sum - rank}. Sizes and
     * sums are walked downwards so that a rank is never taken twice. With at most
     * {@value #EXACT_LIMIT} ranks the counts stay below C(60, 30) ≈ 1.2 × 10<sup>17</sup>, well
     * within a {@code long}.
     */
    private static long[] countChoicesByRankSum(int[] ranks, int groupSize) {
        int maxSum = Arrays.stream(ranks).sum();
        // choices[size][sum]: ways to choose `size` of the ranks seen so far, adding up to `sum`
        long[][] choices = new long[groupSize + 1][maxSum + 1];
        choices[0][0] = 1; // choosing nothing adds up to zero, in exactly one way

        for (int rank : ranks) {
            for (int size = groupSize; size >= 1; size--) {
                for (int sum = maxSum; sum >= rank; sum--) {
                    choices[size][sum] += choices[size - 1][sum - rank];
                }
            }
        }
        return choices[groupSize];
    }

    /**
     * Normal approximation of the p-value, with the usual corrections for ties (which shrink the
     * variance) and for continuity (U moves in steps of a half, the normal curve does not).
     */
    private static double normalApproximationPValue(int[] doubledRanks, int sizeA, int sizeB, double u) {
        int n = sizeA + sizeB;
        double meanU = sizeA * (double) sizeB / 2;

        var tiedGroupSizes = new HashMap<Integer, Integer>();
        for (int rank : doubledRanks) {
            tiedGroupSizes.merge(rank, 1, Integer::sum);
        }
        double tieCorrection = tiedGroupSizes.values().stream()
                        .mapToDouble(t -> (double) t * t * t - t)
                        .sum()
                / ((double) n * (n - 1));
        double varianceU = sizeA * (double) sizeB / 12 * (n + 1 - tieCorrection);
        if (varianceU <= 0) {
            return 1.0; // every value is the same
        }

        double z = Math.max(0, Math.abs(u - meanU) - 0.5) / Math.sqrt(varianceU);
        return 2 * (1 - standardNormalCdf(z));
    }

    /**
     * Ranks 1..n of the values in ascending order, tied values sharing the average of their ranks;
     * every rank doubled (see the class comment).
     */
    private static int[] doubledRanks(double[] values) {
        int[] ascending = IntStream.range(0, values.length)
                .boxed()
                .sorted(Comparator.comparingDouble(i -> values[i]))
                .mapToInt(Integer::intValue)
                .toArray();
        int[] doubledRanks = new int[values.length];

        int first = 0;
        while (first < ascending.length) {
            int last = first;
            while (last + 1 < ascending.length && values[ascending[last + 1]] == values[ascending[first]]) {
                last++;
            }
            // Positions first..last hold ranks first+1..last+1; twice their average is their sum of ends.
            int doubledAverageRank = (first + 1) + (last + 1);
            for (int position = first; position <= last; position++) {
                doubledRanks[ascending[position]] = doubledAverageRank;
            }
            first = last + 1;
        }
        return doubledRanks;
    }

    /**
     * Coefficients of the polynomial in {@code t} inside the exponent of Numerical Recipes' erfc,
     * lowest power first.
     */
    private static final double[] ERFC_COEFFICIENTS = {
        -1.26551223,
        1.00002368,
        0.37409196,
        0.09678418,
        -0.18628806,
        0.27886807,
        -1.13520398,
        1.48851587,
        -0.82215223,
        0.17087277
    };

    /** Φ(x), the standard normal CDF, via Numerical Recipes' erfc (absolute error below 1.2e-7). */
    static double standardNormalCdf(double x) {
        double z = Math.abs(x) / Math.sqrt(2);
        double t = 1 / (1 + 0.5 * z);
        double erfc = t * Math.exp(-z * z + polynomial(ERFC_COEFFICIENTS, t));
        return x >= 0 ? 1 - erfc / 2 : erfc / 2;
    }

    /** {@code c[0] + c[1]·t + c[2]·t² + …}, evaluated from the highest power down (Horner's method). */
    private static double polynomial(double[] coefficients, double t) {
        double value = 0;
        for (int power = coefficients.length - 1; power >= 0; power--) {
            value = value * t + coefficients[power];
        }
        return value;
    }

    /**
     * The smallest two-sided p-value an exact Mann–Whitney test can give for these sample sizes:
     * the two complete separations (every a above every b, or below) out of all C(n1 + n2, n1)
     * ways to split the runs.
     */
    static double smallestPossibleP(int n1, int n2) {
        return Math.min(1.0, 2 / binomial(n1 + n2, Math.min(n1, n2)));
    }

    /**
     * Benjamini–Hochberg adjusted p-values (q-values), in the order of the input. Testing many
     * frames at once, some would look significant by chance; rejecting only q-values below α keeps
     * the expected share of false findings at α.
     */
    static double[] benjaminiHochberg(double[] pValues) {
        int m = pValues.length;
        int[] ascending = IntStream.range(0, m)
                .boxed()
                .sorted(Comparator.comparingDouble(i -> pValues[i]))
                .mapToInt(Integer::intValue)
                .toArray();

        double[] qValues = new double[m];
        double smallestSoFar = 1.0;
        // From the largest p-value down: q = p × m / rank, never more than the q above it.
        for (int rank = m; rank >= 1; rank--) {
            int index = ascending[rank - 1];
            smallestSoFar = Math.min(smallestSoFar, pValues[index] * m / rank);
            qValues[index] = smallestSoFar;
        }
        return qValues;
    }

    static double median(double[] values) {
        if (values.length == 0) {
            throw new IllegalArgumentException("no values");
        }
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        int middle = sorted.length / 2;
        return sorted.length % 2 == 1 ? sorted[middle] : (sorted[middle - 1] + sorted[middle]) / 2;
    }

    /** Standard deviation over mean: 0.25 means runs typically differ by 25 %. Zero for a zero mean. */
    static double coefficientOfVariation(double[] values) {
        double mean = Arrays.stream(values).average().orElse(0);
        if (mean == 0) {
            return 0;
        }
        double sumOfSquares =
                Arrays.stream(values).map(v -> (v - mean) * (v - mean)).sum();
        double standardDeviation = Math.sqrt(sumOfSquares / Math.max(1, values.length - 1));
        return standardDeviation / Math.abs(mean);
    }

    private static double binomial(int n, int k) {
        double result = 1;
        for (int i = 1; i <= k; i++) {
            result = result * (n - k + i) / i;
        }
        return result;
    }

    private static double[] concat(double[] a, double[] b) {
        double[] pooled = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, pooled, a.length, b.length);
        return pooled;
    }
}
