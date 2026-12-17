package io.github.christianivanov.flightcheck.diff;

import io.github.christianivanov.flightcheck.core.FrameKey;
import io.github.christianivanov.flightcheck.core.MetricId;
import io.github.christianivanov.flightcheck.core.MetricSnapshot;
import io.github.christianivanov.flightcheck.core.Normalization;
import io.github.christianivanov.flightcheck.diff.Finding.Kind;
import io.github.christianivanov.flightcheck.diff.ScenarioComparison.Status;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;

/**
 * Compares base and head recordings scenario by scenario.
 *
 * <p>For every metric, whole-scenario and per application frame:
 * <ol>
 *   <li>The change of the median must be <em>material</em> (see {@link Threshold}). Changes too
 *       small to matter are dropped before any test is run.</li>
 *   <li>Each material change gets a two-sided Mann–Whitney U test over the per-run values.</li>
 *   <li>The p-values of a scenario's material changes are adjusted together with
 *       Benjamini–Hochberg, and a change is a finding when its q-value is below α.</li>
 * </ol>
 *
 * <p>Testing only material changes keeps the family small. That matters: with five runs per side
 * the smallest p-value Mann–Whitney can produce is 2/252 ≈ 0.008, so a correction over every frame
 * in a stack-rich application would make any finding impossible.
 */
public final class ComparisonEngine {

    private static final double NOISY_BASE_CV = 0.25;

    private final DiffConfig config;

    public ComparisonEngine(DiffConfig config) {
        this.config = Objects.requireNonNull(config, "config");
    }

    /**
     * @param base snapshots of the base side, by scenario
     * @param head snapshots of the head side, by scenario
     */
    public Comparison compare(Map<String, List<MetricSnapshot>> base, Map<String, List<MetricSnapshot>> head) {
        var scenarios = new TreeSet<String>();
        scenarios.addAll(base.keySet());
        scenarios.addAll(head.keySet());

        var results = new ArrayList<ScenarioComparison>();
        for (String scenario : scenarios) {
            var baseRuns = base.getOrDefault(scenario, List.of());
            var headRuns = head.getOrDefault(scenario, List.of());
            results.add(compareScenario(scenario, baseRuns, headRuns));
        }
        return new Comparison(assignIds(results), config);
    }

    private ScenarioComparison compareScenario(String scenario, List<MetricSnapshot> base, List<MetricSnapshot> head) {
        if (base.isEmpty()) {
            return new ScenarioComparison(scenario, Status.ADDED, 0, head.size(), List.of(), List.of());
        }
        if (head.isEmpty()) {
            return new ScenarioComparison(scenario, Status.REMOVED, base.size(), 0, List.of(), List.of());
        }
        if (base.size() < config.minRuns() || head.size() < config.minRuns()) {
            return new ScenarioComparison(scenario, Status.INSUFFICIENT_DATA, base.size(), head.size(), List.of(),
                    List.of("needs at least %d runs per side, has %d base and %d head"
                            .formatted(config.minRuns(), base.size(), head.size())));
        }
        double smallestP = Statistics.smallestPossibleP(base.size(), head.size());
        if (smallestP >= config.alpha()) {
            return new ScenarioComparison(scenario, Status.INSUFFICIENT_DATA, base.size(), head.size(), List.of(),
                    List.of(String.format(Locale.ROOT,
                            "with %d base and %d head runs the smallest possible p-value is %.3f, not below α = %s: "
                                    + "add runs so that a real difference can be told apart",
                            base.size(), head.size(), smallestP, config.alpha())));
        }

        var warnings = new ArrayList<String>();
        var all = new ArrayList<MetricSnapshot>(base);
        all.addAll(head);
        if (all.stream().anyMatch(s -> s.meta().normalization() == Normalization.PER_SECOND)) {
            warnings.add("some recordings have no iteration markers: values are per second, "
                    + "which is only fair if both sides ran the same load for the same time");
        }
        var unmeasured = EnumSet.noneOf(MetricId.class);
        all.forEach(s -> unmeasured.addAll(s.meta().missingMetrics()));
        if (!unmeasured.isEmpty()) {
            warnings.add("not recorded, so not compared: " + unmeasured.stream()
                    .map(MetricId::label).collect(Collectors.joining(", ")));
        }

        var candidates = new ArrayList<Candidate>();
        for (MetricId metric : MetricId.values()) {
            if (unmeasured.contains(metric)) {
                continue;
            }
            var threshold = config.threshold(metric);
            if (metric.hasGlobal()) {
                double[] b = values(base, s -> s.global(metric).orElse(0.0));
                double[] h = values(head, s -> s.global(metric).orElse(0.0));
                addIfMaterial(candidates, metric, null, b, h, threshold);
                if (metric == MetricId.ALLOC_BYTES) {
                    double cv = Statistics.coefficientOfVariation(b);
                    if (cv > NOISY_BASE_CV) {
                        warnings.add(String.format(Locale.ROOT,
                                "base runs disagree on allocation by %.0f %% (coefficient of variation): "
                                        + "the workload may not be deterministic", cv * 100));
                    }
                }
            }
            if (metric.hasFrames()) {
                var frames = new TreeSet<FrameKey>();
                all.forEach(s -> frames.addAll(s.frames(metric).keySet()));
                for (FrameKey frame : frames) {
                    double[] b = values(base, s -> s.frame(metric, frame));
                    double[] h = values(head, s -> s.frame(metric, frame));
                    addIfMaterial(candidates, metric, frame, b, h, threshold);
                }
            }
        }

        double[] q = Statistics.benjaminiHochberg(candidates.stream().mapToDouble(Candidate::p).toArray());
        var findings = new ArrayList<Finding>();
        for (int i = 0; i < candidates.size(); i++) {
            if (q[i] < config.alpha()) {
                findings.add(toFinding(scenario, candidates.get(i), q[i], base, head));
            }
        }
        findings.sort(FINDING_ORDER);
        return new ScenarioComparison(scenario, Status.COMPARED, base.size(), head.size(), findings, warnings);
    }

    private record Candidate(MetricId metric, FrameKey frame, double[] base, double[] head,
                             double baseMedian, double headMedian, double p) {
    }

    private static void addIfMaterial(
            List<Candidate> candidates, MetricId metric, FrameKey frame, double[] base, double[] head, Threshold threshold) {
        double baseMedian = Statistics.median(base);
        double headMedian = Statistics.median(head);
        if (!threshold.isMaterial(baseMedian, headMedian)) {
            return;
        }
        double p = Statistics.mannWhitney(head, base).p();
        candidates.add(new Candidate(metric, frame, base, head, baseMedian, headMedian, p));
    }

    private Finding toFinding(String scenario, Candidate c, double q, List<MetricSnapshot> base, List<MetricSnapshot> head) {
        Kind kind = c.headMedian() > c.baseMedian() ? Kind.REGRESSION : Kind.IMPROVEMENT;
        var threshold = config.threshold(c.metric());
        Optional<FrameKey> frame = Optional.ofNullable(c.frame());
        Optional<FrameKey> leaf = frame.flatMap(f -> dominantLeaf(c.metric(), f, head).or(() -> dominantLeaf(c.metric(), f, base)));
        Set<FrameKey> callers = frame.map(f -> {
            var union = new TreeSet<FrameKey>();
            base.forEach(s -> union.addAll(s.callers().getOrDefault(f, Set.of())));
            head.forEach(s -> union.addAll(s.callers().getOrDefault(f, Set.of())));
            return (Set<FrameKey>) union;
        }).orElse(Set.of());
        return new Finding("", scenario, kind, severity(kind, threshold, c.baseMedian(), c.headMedian()),
                c.metric(), frame, leaf, callers, boxed(c.base()), boxed(c.head()),
                c.baseMedian(), c.headMedian(), c.p(), q);
    }

    /**
     * Severity of a change: {@code CRITICAL} for at least +50 % and ten floors (or five triggers),
     * otherwise {@code WARNING}; then capped by how reliable the metric is.
     */
    static Severity severity(Kind kind, Threshold threshold, double base, double head) {
        if (kind == Kind.IMPROVEMENT) {
            return Severity.INFO;
        }
        double delta = head - base;
        double relative = base == 0 ? Double.POSITIVE_INFINITY : delta / Math.abs(base);
        boolean large = relative >= 0.5 && delta >= 10 * threshold.floor();
        boolean manyMore = !Double.isNaN(threshold.absoluteTrigger()) && delta >= 5 * threshold.absoluteTrigger();
        Severity severity = large || manyMore ? Severity.CRITICAL : Severity.WARNING;
        return switch (threshold.reliability()) {
            case HIGH -> severity;
            case MEDIUM -> severity == Severity.CRITICAL && relative < 1.0 ? Severity.WARNING : severity;
            case LOW -> relative >= 1.0 ? Severity.WARNING : Severity.INFO;
        };
    }

    private static Optional<FrameKey> dominantLeaf(MetricId metric, FrameKey frame, List<MetricSnapshot> runs) {
        var votes = new HashMap<FrameKey, Integer>();
        for (var run : runs) {
            var leaf = run.leaves().getOrDefault(metric, Map.of()).get(frame);
            if (leaf != null) {
                votes.merge(leaf, 1, Integer::sum);
            }
        }
        return votes.entrySet().stream()
                .max(Map.Entry.<FrameKey, Integer>comparingByValue().thenComparing(Map.Entry::getKey, Comparator.reverseOrder()))
                .map(Map.Entry::getKey);
    }

    /** Regressions first, then by severity, metric and the size of the change. */
    private static final Comparator<Finding> FINDING_ORDER = Comparator
            .comparing(Finding::kind)
            .thenComparing(Finding::severity, Comparator.reverseOrder())
            .thenComparing(Finding::metric)
            .thenComparing(f -> f.frame().isPresent())
            .thenComparing(f -> Math.abs(f.relativeDelta()), Comparator.reverseOrder())
            .thenComparing(f -> f.frame().map(FrameKey::toString).orElse(""));

    private static List<ScenarioComparison> assignIds(List<ScenarioComparison> scenarios) {
        int next = 1;
        var numbered = new ArrayList<ScenarioComparison>();
        for (var s : scenarios) {
            var findings = new ArrayList<Finding>();
            for (var f : s.findings()) {
                findings.add(f.withId("F" + next++));
            }
            numbered.add(new ScenarioComparison(s.scenario(), s.status(), s.baseRuns(), s.headRuns(), findings, s.warnings()));
        }
        return numbered;
    }

    private static double[] values(List<MetricSnapshot> runs, ToDoubleFunction<MetricSnapshot> value) {
        return runs.stream().mapToDouble(value).toArray();
    }

    private static List<Double> boxed(double[] values) {
        return Arrays.stream(values).boxed().toList();
    }
}
