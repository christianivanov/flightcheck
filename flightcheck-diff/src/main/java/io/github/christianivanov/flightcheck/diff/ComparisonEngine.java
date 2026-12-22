package io.github.christianivanov.flightcheck.diff;

import io.github.christianivanov.flightcheck.core.FrameKey;
import io.github.christianivanov.flightcheck.core.MetricId;
import io.github.christianivanov.flightcheck.core.MetricSnapshot;
import io.github.christianivanov.flightcheck.core.Normalization;
import io.github.christianivanov.flightcheck.core.Unmeasured;
import io.github.christianivanov.flightcheck.diff.Finding.Kind;
import io.github.christianivanov.flightcheck.diff.ScenarioComparison.Status;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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
 *   <li>Work that only moved between methods is no finding: extracting a method takes
 *       allocations from one frame to another, and nothing got slower.</li>
 * </ol>
 *
 * <p>Testing only material changes keeps the family small. That matters: with five runs per side
 * the smallest p-value Mann–Whitney can produce is 2/252 ≈ 0.008, so a correction over every frame
 * in a stack-rich application would make any finding impossible.
 */
public final class ComparisonEngine {

    /** Above this coefficient of variation the base runs are too noisy to trust without a warning. */
    private static final double NOISY_BASE_CV = 0.25;

    /** Regressions first, then by severity, metric and the size of the change. */
    private static final Comparator<Finding> FINDING_ORDER = Comparator.comparing(Finding::kind)
            .thenComparing(Finding::severity, Comparator.reverseOrder())
            .thenComparing(Finding::metric)
            .thenComparing(finding -> finding.frame().isPresent())
            .thenComparing(finding -> Math.abs(finding.relativeDelta()), Comparator.reverseOrder())
            .thenComparing(finding -> finding.frame().map(FrameKey::toString).orElse(""));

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
        return new Comparison(numberFindings(results), config);
    }

    // ---------------------------------------------------------------- one scenario

    private ScenarioComparison compareScenario(String scenario, List<MetricSnapshot> base, List<MetricSnapshot> head) {
        if (base.isEmpty()) {
            return new ScenarioComparison(scenario, Status.ADDED, 0, head.size(), List.of(), List.of());
        }
        if (head.isEmpty()) {
            return new ScenarioComparison(scenario, Status.REMOVED, base.size(), 0, List.of(), List.of());
        }
        var tooFewRuns = whyTooFewRuns(base.size(), head.size());
        if (tooFewRuns.isPresent()) {
            return new ScenarioComparison(
                    scenario, Status.INSUFFICIENT_DATA, base.size(), head.size(), List.of(), List.of(tooFewRuns.get()));
        }

        var unmeasured = unmeasuredMetrics(base, head);
        var candidates = materialChanges(base, head, unmeasured.keySet());
        var findings = significantFindings(scenario, candidates, base, head);
        var warnings = warnings(base, head, unmeasured);
        return new ScenarioComparison(scenario, Status.COMPARED, base.size(), head.size(), findings, warnings);
    }

    /**
     * Why these run counts cannot show a difference, if they cannot: fewer runs than configured,
     * or so few that even completely separated samples would not reach α.
     */
    private Optional<String> whyTooFewRuns(int baseRuns, int headRuns) {
        if (baseRuns < config.minRuns() || headRuns < config.minRuns()) {
            return Optional.of("needs at least %d runs per side, has %d base and %d head"
                    .formatted(config.minRuns(), baseRuns, headRuns));
        }
        double smallestP = Statistics.smallestPossibleP(baseRuns, headRuns);
        if (smallestP >= config.alpha()) {
            return Optional.of(String.format(
                    Locale.ROOT,
                    "with %d base and %d head runs the smallest possible p-value is %.3f, not below α = %s: "
                            + "add runs so that a real difference can be told apart",
                    baseRuns,
                    headRuns,
                    smallestP,
                    config.alpha()));
        }
        return Optional.empty();
    }

    // ---------------------------------------------------------------- material changes

    /** A change big enough to matter, waiting for the multiple-testing correction. */
    private record Candidate(
            MetricId metric,
            FrameKey frame,
            double[] base,
            double[] head,
            double baseMedian,
            double headMedian,
            double p) {}

    /** Every whole-scenario and per-frame change that passes its {@link Threshold}, with its p-value. */
    private List<Candidate> materialChanges(
            List<MetricSnapshot> base, List<MetricSnapshot> head, Set<MetricId> unmeasured) {
        var candidates = new ArrayList<Candidate>();
        for (MetricId metric : MetricId.values()) {
            if (unmeasured.contains(metric)) {
                continue;
            }
            if (metric.hasGlobal()) {
                double[] baseValues = values(base, run -> run.global(metric).orElse(0.0));
                double[] headValues = values(head, run -> run.global(metric).orElse(0.0));
                testIfMaterial(metric, null, baseValues, headValues).ifPresent(candidates::add);
            }
            if (metric.hasFrames()) {
                for (FrameKey frame : framesSeen(metric, base, head)) {
                    double[] baseValues = values(base, run -> run.frame(metric, frame));
                    double[] headValues = values(head, run -> run.frame(metric, frame));
                    testIfMaterial(metric, frame, baseValues, headValues).ifPresent(candidates::add);
                }
            }
        }
        return candidates;
    }

    private Optional<Candidate> testIfMaterial(MetricId metric, FrameKey frame, double[] base, double[] head) {
        double baseMedian = Statistics.median(base);
        double headMedian = Statistics.median(head);
        if (!config.threshold(metric).isMaterial(baseMedian, headMedian)) {
            return Optional.empty();
        }
        double p = Statistics.mannWhitney(head, base).p();
        return Optional.of(new Candidate(metric, frame, base, head, baseMedian, headMedian, p));
    }

    // ---------------------------------------------------------------- findings

    /** The candidates whose Benjamini–Hochberg q-value is below α and that are not just moved work, worst first. */
    private List<Finding> significantFindings(
            String scenario, List<Candidate> candidates, List<MetricSnapshot> base, List<MetricSnapshot> head) {
        double[] pValues = candidates.stream().mapToDouble(Candidate::p).toArray();
        double[] qValues = Statistics.benjaminiHochberg(pValues);

        var findings = new ArrayList<Finding>();
        for (int i = 0; i < candidates.size(); i++) {
            if (qValues[i] < config.alpha()) {
                findings.add(toFinding(scenario, candidates.get(i), qValues[i], base, head));
            }
        }
        findings.removeAll(movedBetweenFrames(findings));
        findings.sort(FINDING_ORDER);
        return findings;
    }

    /**
     * The per-frame findings of each metric whose frames add up to the same as before: what some
     * lost, others gained. Only significant changes are added up, because the noise of an
     * unrelated frame can be as large as the work that moved.
     */
    private List<Finding> movedBetweenFrames(List<Finding> findings) {
        var findingsByMetric = findings.stream()
                .filter(finding -> finding.frame().isPresent())
                .collect(Collectors.groupingBy(Finding::metric));

        var moved = new ArrayList<Finding>();
        findingsByMetric.forEach((metric, frameFindings) -> {
            double baseTotal =
                    frameFindings.stream().mapToDouble(Finding::baseMedian).sum();
            double headTotal =
                    frameFindings.stream().mapToDouble(Finding::headMedian).sum();
            if (!config.threshold(metric).isMaterial(baseTotal, headTotal)) {
                moved.addAll(frameFindings);
            }
        });
        return moved;
    }

    private Finding toFinding(
            String scenario, Candidate candidate, double q, List<MetricSnapshot> base, List<MetricSnapshot> head) {
        MetricId metric = candidate.metric();
        Kind kind = candidate.headMedian() > candidate.baseMedian() ? Kind.REGRESSION : Kind.IMPROVEMENT;
        Severity severity = severity(kind, config.threshold(metric), candidate.baseMedian(), candidate.headMedian());

        Optional<FrameKey> frame = Optional.ofNullable(candidate.frame());
        Optional<FrameKey> leaf =
                frame.flatMap(f -> dominantLeaf(metric, f, head).or(() -> dominantLeaf(metric, f, base)));
        Set<FrameKey> callers = frame.isPresent() ? callersSeen(frame.get(), base, head) : Set.of();

        return new Finding(
                "",
                scenario,
                kind,
                severity,
                metric,
                frame,
                leaf,
                callers,
                boxed(candidate.base()),
                boxed(candidate.head()),
                candidate.baseMedian(),
                candidate.headMedian(),
                candidate.p(),
                q);
    }

    /**
     * How bad a significant change is.
     *
     * <ul>
     *   <li>Improvements are always {@code INFO}.</li>
     *   <li>A regression is {@code CRITICAL} when it is large (at least +50 % and ten times the
     *       floor) or when it adds many events (five times the absolute trigger); otherwise it is a
     *       {@code WARNING}.</li>
     *   <li>Less reliable metrics need more: a {@code MEDIUM} one is only critical from +100 %, a
     *       {@code LOW} one is a warning from +100 % and otherwise only information.</li>
     * </ul>
     */
    static Severity severity(Kind kind, Threshold threshold, double baseMedian, double headMedian) {
        if (kind == Kind.IMPROVEMENT) {
            return Severity.INFO;
        }
        double delta = headMedian - baseMedian;
        double relative = baseMedian == 0 ? Double.POSITIVE_INFINITY : delta / Math.abs(baseMedian);
        boolean doubledOrMore = relative >= 1.0;

        boolean large = relative >= 0.5 && delta >= 10 * threshold.floor();
        boolean manyMoreEvents = threshold.hasAbsoluteTrigger() && delta >= 5 * threshold.absoluteTrigger();
        Severity bySize = large || manyMoreEvents ? Severity.CRITICAL : Severity.WARNING;

        return switch (threshold.reliability()) {
            case HIGH -> bySize;
            case MEDIUM -> bySize == Severity.CRITICAL && !doubledOrMore ? Severity.WARNING : bySize;
            case LOW -> doubledOrMore ? Severity.WARNING : Severity.INFO;
        };
    }

    /** The leaf most runs name for this frame; ties go to the smallest leaf, so the result is stable. */
    private static Optional<FrameKey> dominantLeaf(MetricId metric, FrameKey frame, List<MetricSnapshot> runs) {
        var votes = new HashMap<FrameKey, Integer>();
        for (var run : runs) {
            var leaf = run.leaves().getOrDefault(metric, Map.of()).get(frame);
            if (leaf != null) {
                votes.merge(leaf, 1, Integer::sum);
            }
        }
        return votes.entrySet().stream()
                .max(Map.Entry.<FrameKey, Integer>comparingByValue()
                        .thenComparing(Map.Entry::getKey, Comparator.reverseOrder()))
                .map(Map.Entry::getKey);
    }

    // ---------------------------------------------------------------- warnings

    private static List<String> warnings(
            List<MetricSnapshot> base, List<MetricSnapshot> head, Map<MetricId, Unmeasured> unmeasured) {
        var warnings = new ArrayList<String>();
        if (allRuns(base, head).anyMatch(run -> run.meta().normalization() == Normalization.PER_SECOND)) {
            warnings.add("some recordings have no iteration markers: values are per second, "
                    + "which is only fair if both sides ran the same load for the same time");
        }
        if (allRuns(base, head).anyMatch(run -> run.meta().normalization() == Normalization.PER_RUN)) {
            warnings.add("totals across all tests of a run, because this JDK does not timestamp these events "
                    + "and they cannot be told apart per test: a pull request that adds tests can raise them too");
        }
        for (Unmeasured reason : Unmeasured.values()) {
            var metrics = unmeasured.entrySet().stream()
                    .filter(entry -> entry.getValue() == reason)
                    .map(entry -> entry.getKey().label())
                    .toList();
            reason.warning()
                    .filter(warning -> !metrics.isEmpty())
                    .ifPresent(warning -> warnings.add(warning + ": " + String.join(", ", metrics)));
        }
        if (!unmeasured.containsKey(MetricId.ALLOC_BYTES)) {
            double variation = Statistics.coefficientOfVariation(
                    values(base, run -> run.global(MetricId.ALLOC_BYTES).orElse(0.0)));
            if (variation > NOISY_BASE_CV) {
                warnings.add(String.format(
                        Locale.ROOT,
                        "base runs disagree on allocation by %.0f %% (coefficient of variation): "
                                + "the workload may not be deterministic",
                        variation * 100));
            }
        }
        return warnings;
    }

    // ---------------------------------------------------------------- helpers

    /** Metrics some run has no value for, with the reason; the first reason found wins. */
    private static Map<MetricId, Unmeasured> unmeasuredMetrics(List<MetricSnapshot> base, List<MetricSnapshot> head) {
        var unmeasured = new EnumMap<MetricId, Unmeasured>(MetricId.class);
        allRuns(base, head).forEach(run -> run.meta().unmeasured().forEach(unmeasured::putIfAbsent));
        return unmeasured;
    }

    private static SortedSet<FrameKey> framesSeen(
            MetricId metric, List<MetricSnapshot> base, List<MetricSnapshot> head) {
        var frames = new TreeSet<FrameKey>();
        allRuns(base, head).forEach(run -> frames.addAll(run.frames(metric).keySet()));
        return frames;
    }

    private static SortedSet<FrameKey> callersSeen(
            FrameKey frame, List<MetricSnapshot> base, List<MetricSnapshot> head) {
        var callers = new TreeSet<FrameKey>();
        allRuns(base, head).forEach(run -> callers.addAll(run.callers().getOrDefault(frame, Set.of())));
        return callers;
    }

    /** Gives findings the ids F1, F2, … across all scenarios, in report order. */
    private static List<ScenarioComparison> numberFindings(List<ScenarioComparison> scenarios) {
        int next = 1;
        var numbered = new ArrayList<ScenarioComparison>();
        for (var scenario : scenarios) {
            var findings = new ArrayList<Finding>();
            for (var finding : scenario.findings()) {
                findings.add(finding.withId("F" + next++));
            }
            numbered.add(new ScenarioComparison(
                    scenario.scenario(),
                    scenario.status(),
                    scenario.baseRuns(),
                    scenario.headRuns(),
                    findings,
                    scenario.warnings()));
        }
        return numbered;
    }

    private static Stream<MetricSnapshot> allRuns(List<MetricSnapshot> base, List<MetricSnapshot> head) {
        return Stream.concat(base.stream(), head.stream());
    }

    private static double[] values(List<MetricSnapshot> runs, ToDoubleFunction<MetricSnapshot> value) {
        return runs.stream().mapToDouble(value).toArray();
    }

    private static List<Double> boxed(double[] values) {
        return Arrays.stream(values).boxed().toList();
    }
}
