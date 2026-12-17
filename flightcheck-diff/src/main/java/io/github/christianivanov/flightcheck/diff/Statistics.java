package io.github.christianivanov.flightcheck.diff;

import java.util.Arrays;
import java.util.Comparator;
import java.util.stream.IntStream;

/** The statistics flightcheck needs, implemented on the JDK alone. */
final class Statistics {

    /** Above this many observations in total, the exact distribution gives way to the normal one. */
    private static final int EXACT_LIMIT = 60;

    private Statistics() {
    }

    /**
     * Mann–Whitney U, two-sided.
     *
     * @param u the U statistic of {@code a}: how many (a, b) pairs have a &gt; b, ties counting half
     * @param p two-sided p-value
     */
    record MannWhitney(double u, double p) {
    }

    /**
     * Two-sided Mann–Whitney U test. Exact for up to {@value #EXACT_LIMIT} observations, ties
     * included: the p-value is the share of all ways to split the pooled mid-ranks into groups of
     * the same sizes whose rank sum is at least as far from its mean as the observed one. Larger
     * samples use the normal approximation with tie and continuity corrections.
     */
    static MannWhitney mannWhitney(double[] a, double[] b) {
        int n1 = a.length;
        int n2 = b.length;
        if (n1 == 0 || n2 == 0) {
            throw new IllegalArgumentException("both samples need at least one value");
        }
        int n = n1 + n2;
        double[] pooled = new double[n];
        System.arraycopy(a, 0, pooled, 0, n1);
        System.arraycopy(b, 0, pooled, n1, n2);
        int[] doubledRanks = doubledMidRanks(pooled);

        long observedSum2 = 0; // rank sum of a, doubled so that mid-ranks stay integers
        for (int i = 0; i < n1; i++) {
            observedSum2 += doubledRanks[i];
        }
        double u = observedSum2 / 2.0 - n1 * (n1 + 1) / 2.0;

        double p = n <= EXACT_LIMIT
                ? exactTwoSided(doubledRanks, n1, observedSum2)
                : normalTwoSided(doubledRanks, n1, n2, u);
        return new MannWhitney(u, Math.min(1.0, p));
    }

    /** Ranks 1..n of the values, ties sharing their mid-rank, all doubled. */
    private static int[] doubledMidRanks(double[] values) {
        int n = values.length;
        Integer[] order = IntStream.range(0, n).boxed().toArray(Integer[]::new);
        Arrays.sort(order, Comparator.comparingDouble(i -> values[i]));
        int[] ranks = new int[n];
        int i = 0;
        while (i < n) {
            int j = i;
            while (j + 1 < n && Double.compare(values[order[j + 1]], values[order[i]]) == 0) {
                j++;
            }
            int doubledMidRank = (i + 1) + (j + 1); // 2 × (first + last) / 2
            for (int k = i; k <= j; k++) {
                ranks[order[k]] = doubledMidRank;
            }
            i = j + 1;
        }
        return ranks;
    }

    private static double exactTwoSided(int[] doubledRanks, int n1, long observedSum2) {
        int n = doubledRanks.length;
        int maxSum = Arrays.stream(doubledRanks).sum();
        // ways[k][s]: number of subsets of size k with doubled rank sum s
        double[][] ways = new double[n1 + 1][maxSum + 1];
        ways[0][0] = 1;
        for (int rank : doubledRanks) {
            for (int k = n1; k >= 1; k--) {
                double[] to = ways[k];
                double[] from = ways[k - 1];
                for (int s = maxSum; s >= rank; s--) {
                    if (from[s - rank] != 0) {
                        to[s] += from[s - rank];
                    }
                }
            }
        }
        double mean2 = (double) n1 * (n + 1); // doubled mean rank sum
        double observedDistance = Math.abs(observedSum2 - mean2);
        double total = 0;
        double asExtreme = 0;
        for (int s = 0; s <= maxSum; s++) {
            double count = ways[n1][s];
            if (count == 0) {
                continue;
            }
            total += count;
            if (Math.abs(s - mean2) >= observedDistance - 1e-9) {
                asExtreme += count;
            }
        }
        return asExtreme / total;
    }

    private static double normalTwoSided(int[] doubledRanks, int n1, int n2, double u) {
        int n = n1 + n2;
        double mean = n1 * (double) n2 / 2;
        // Tie correction: Σ (t³ − t) over groups of tied values.
        var counts = new java.util.HashMap<Integer, Integer>();
        for (int rank : doubledRanks) {
            counts.merge(rank, 1, Integer::sum);
        }
        double ties = counts.values().stream().mapToDouble(t -> (double) t * t * t - t).sum();
        double variance = n1 * (double) n2 / 12 * ((n + 1) - ties / ((double) n * (n - 1)));
        if (variance <= 0) {
            return 1.0;
        }
        double z = (Math.abs(u - mean) - 0.5) / Math.sqrt(variance);
        return 2 * (1 - standardNormalCdf(Math.max(z, 0)));
    }

    /** Φ(x), via the complementary error function (Numerical Recipes' erfc, |error| &lt; 1.2e-7). */
    static double standardNormalCdf(double x) {
        double z = Math.abs(x) / Math.sqrt(2);
        double t = 1 / (1 + 0.5 * z);
        double erfc = t * Math.exp(-z * z - 1.26551223 + t * (1.00002368 + t * (0.37409196 + t * (0.09678418
                + t * (-0.18628806 + t * (0.27886807 + t * (-1.13520398 + t * (1.48851587
                + t * (-0.82215223 + t * 0.17087277)))))))));
        return x >= 0 ? 1 - erfc / 2 : erfc / 2;
    }

    /**
     * Benjamini–Hochberg adjusted p-values (q-values), in the order of the input. A hypothesis is
     * rejected at false discovery rate α when its q-value is below α.
     */
    static double[] benjaminiHochberg(double[] pValues) {
        int m = pValues.length;
        Integer[] order = IntStream.range(0, m).boxed().toArray(Integer[]::new);
        Arrays.sort(order, Comparator.comparingDouble(i -> pValues[i]));
        double[] adjusted = new double[m];
        double running = 1.0;
        for (int rank = m; rank >= 1; rank--) {
            int index = order[rank - 1];
            running = Math.min(running, pValues[index] * m / rank);
            adjusted[index] = running;
        }
        return adjusted;
    }

    /**
     * The smallest two-sided p-value an exact Mann–Whitney test can give for these sample sizes:
     * both complete separations out of all C(n1 + n2, n1) splits.
     */
    static double smallestPossibleP(int n1, int n2) {
        double splits = 1;
        int n = n1 + n2;
        int k = Math.min(n1, n2);
        for (int i = 1; i <= k; i++) {
            splits = splits * (n - k + i) / i;
        }
        return Math.min(1.0, 2 / splits);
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

    /** Coefficient of variation: standard deviation over mean; zero when the mean is zero. */
    static double coefficientOfVariation(double[] values) {
        double mean = Arrays.stream(values).average().orElse(0);
        if (mean == 0) {
            return 0;
        }
        double variance = Arrays.stream(values).map(v -> (v - mean) * (v - mean)).sum() / Math.max(1, values.length - 1);
        return Math.sqrt(variance) / Math.abs(mean);
    }
}
