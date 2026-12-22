package io.github.christianivanov.flightcheck.diff;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.christianivanov.flightcheck.core.FrameKey;
import io.github.christianivanov.flightcheck.core.MetricId;
import io.github.christianivanov.flightcheck.core.MetricSnapshot;
import io.github.christianivanov.flightcheck.core.Normalization;
import io.github.christianivanov.flightcheck.core.RecordingMeta;
import io.github.christianivanov.flightcheck.core.Unmeasured;
import io.github.christianivanov.flightcheck.diff.Finding.Kind;
import io.github.christianivanov.flightcheck.diff.ScenarioComparison.Status;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class ComparisonEngineTest {

    private static final String SCENARIO = "Fixtures.listUpcoming";
    private static final FrameKey REPOSITORY =
            new FrameKey("com.acme.FixtureRepository", "findUpcoming", "()Ljava/util/List;");
    private static final FrameKey MAPPER =
            new FrameKey("com.acme.FixtureMapper", "toDto", "(Lcom/acme/Fixture;)Lcom/acme/Dto;");
    private static final FrameKey CONTROLLER =
            new FrameKey("com.acme.FixtureController", "upcoming", "()Ljava/util/List;");
    private static final FrameKey STRING_BUILDER =
            new FrameKey("java.lang.StringBuilder", "append", "(I)Ljava/lang/StringBuilder;");

    private final ComparisonEngine engine = new ComparisonEngine(DiffConfig.defaults());

    @Test
    void detectsAnNPlusOneQueryOnTheMethodThatIssuesIt() {
        var base = runs(5, i -> new Run().global(MetricId.SOCKET_OPS, 2).frame(MetricId.SOCKET_OPS, REPOSITORY, 2));
        var head = runs(
                5,
                i -> new Run()
                        .global(MetricId.SOCKET_OPS, 21)
                        .frame(MetricId.SOCKET_OPS, REPOSITORY, 21)
                        .caller(REPOSITORY, CONTROLLER));

        var comparison = compare(base, head);

        assertThat(comparison.regressions()).hasSize(2).allSatisfy(f -> {
            assertThat(f.metric()).isEqualTo(MetricId.SOCKET_OPS);
            assertThat(f.severity()).isEqualTo(Severity.CRITICAL);
            assertThat(f.baseMedian()).isEqualTo(2);
            assertThat(f.headMedian()).isEqualTo(21);
            assertThat(f.qValue()).isLessThan(0.05);
        });
        var onFrame = comparison.regressions().stream()
                .filter(f -> f.frame().isPresent())
                .findFirst()
                .orElseThrow();
        assertThat(onFrame.frame()).contains(REPOSITORY);
        assertThat(onFrame.callers()).containsExactly(CONTROLLER);
        assertThat(comparison.worstSeverity()).contains(Severity.CRITICAL);
    }

    @Test
    void oneExtraQueryPerRequestIsAWarning() {
        var base = runs(
                5, i -> new Run().frame(MetricId.SOCKET_OPS, REPOSITORY, 20).global(MetricId.SOCKET_OPS, 20));
        var head = runs(
                5, i -> new Run().frame(MetricId.SOCKET_OPS, REPOSITORY, 21).global(MetricId.SOCKET_OPS, 21));

        var comparison = compare(base, head);

        assertThat(comparison.regressions())
                .isNotEmpty()
                .allSatisfy(f -> assertThat(f.severity()).isEqualTo(Severity.WARNING));
    }

    @Test
    void detectsAllocationGrowthWithRealisticNoise() {
        var base = runs(
                5,
                i -> new Run()
                        .frame(MetricId.ALLOC_BYTES, MAPPER, 40_000 + 300 * i)
                        .leaf(MetricId.ALLOC_BYTES, MAPPER, STRING_BUILDER));
        var head = runs(
                5,
                i -> new Run()
                        .frame(MetricId.ALLOC_BYTES, MAPPER, 70_000 - 400 * i)
                        .leaf(MetricId.ALLOC_BYTES, MAPPER, STRING_BUILDER));

        var finding = compare(base, head).regressions().stream()
                .filter(f -> f.frame().isPresent())
                .findFirst()
                .orElseThrow();

        assertThat(finding.frame()).contains(MAPPER);
        assertThat(finding.leaf()).contains(STRING_BUILDER);
        assertThat(finding.relativeDelta()).isBetween(0.6, 0.8);
        assertThat(finding.severity()).isEqualTo(Severity.CRITICAL);
    }

    @Test
    void newExceptionsAreReportedEvenFromZero() {
        var base = runs(5, i -> new Run().global(MetricId.EXCEPTIONS, 0));
        var head = runs(5, i -> new Run().global(MetricId.EXCEPTIONS, 3).frame(MetricId.EXCEPTIONS, MAPPER, 3));

        var regressions = compare(base, head).regressions();

        assertThat(regressions).extracting(Finding::metric).containsOnly(MetricId.EXCEPTIONS);
        assertThat(regressions).allSatisfy(f -> {
            assertThat(f.relativeDelta()).isInfinite();
            assertThat(f.severity()).isEqualTo(Severity.CRITICAL);
        });
    }

    @Test
    void aCleanRefactorReportsNothing() {
        var base = runs(
                5,
                i -> new Run()
                        .global(MetricId.ALLOC_BYTES, 50_000 + 500 * (i % 3))
                        .frame(MetricId.ALLOC_BYTES, MAPPER, 30_000 + 400 * (i % 2))
                        .global(MetricId.SOCKET_OPS, 2));
        var head = runs(
                5,
                i -> new Run()
                        .global(MetricId.ALLOC_BYTES, 50_200 + 500 * (i % 3))
                        .frame(MetricId.ALLOC_BYTES, MAPPER, 30_100 + 400 * (i % 2))
                        .global(MetricId.SOCKET_OPS, 2));

        var comparison = compare(base, head);

        assertThat(comparison.findings()).isEmpty();
        assertThat(comparison.worstSeverity()).isEmpty();
    }

    @Test
    void workMovedToAnotherMethodIsNotAFinding() {
        var base = runs(5, i -> new Run().frame(MetricId.ALLOC_BYTES, CONTROLLER, 400_000 + 100 * i));
        var head = runs(5, i -> new Run().frame(MetricId.ALLOC_BYTES, MAPPER, 401_000 + 100 * i));

        assertThat(compare(base, head).findings()).isEmpty();
    }

    @Test
    void aNoisyMethodDoesNotHideThatWorkOnlyMoved() {
        // Sampled allocation, in KiB, of a real test on JDK 21 whose pull request extracted a method.
        double[] noisyBase = {783, 505, 788, 781, 511, 369};
        double[] noisyHead = {801, 907, 764, 511, 506, 1007};
        var base = runs(
                6,
                i -> new Run()
                        .frame(MetricId.ALLOC_BYTES, CONTROLLER, 511 * 1024 + i)
                        .frame(MetricId.ALLOC_BYTES, REPOSITORY, noisyBase[i] * 1024));
        var head = runs(
                6,
                i -> new Run()
                        .frame(MetricId.ALLOC_BYTES, MAPPER, 511 * 1024 + i)
                        .frame(MetricId.ALLOC_BYTES, REPOSITORY, noisyHead[i] * 1024));

        assertThat(compare(base, head).findings()).isEmpty();
    }

    @Test
    void workThatGrowsAsItMovesIsStillARegression() {
        var base = runs(5, i -> new Run().frame(MetricId.SOCKET_OPS, REPOSITORY, 2));
        var head = runs(5, i -> new Run().frame(MetricId.SOCKET_OPS, MAPPER, 21));

        assertThat(compare(base, head).regressions())
                .singleElement()
                .satisfies(f -> assertThat(f.frame()).contains(MAPPER));
    }

    @Test
    void aLargeButInconsistentDifferenceIsNotSignificant() {
        var base = runs(
                5,
                i -> new Run()
                        .frame(MetricId.ALLOC_BYTES, MAPPER, new double[] {10_000, 90_000, 20_000, 80_000, 15_000}[i]));
        var head = runs(
                5,
                i -> new Run()
                        .frame(MetricId.ALLOC_BYTES, MAPPER, new double[] {85_000, 12_000, 95_000, 18_000, 30_000}[i]));

        assertThat(compare(base, head).findings()).isEmpty();
    }

    @Test
    void reportsImprovementsSeparately() {
        var base = runs(5, i -> new Run().frame(MetricId.ALLOC_BYTES, MAPPER, 80_000 + 100 * i));
        var head = runs(5, i -> new Run().frame(MetricId.ALLOC_BYTES, MAPPER, 20_000 + 100 * i));

        var comparison = compare(base, head);

        assertThat(comparison.regressions()).isEmpty();
        assertThat(comparison.improvements()).singleElement().satisfies(f -> {
            assertThat(f.kind()).isEqualTo(Kind.IMPROVEMENT);
            assertThat(f.severity()).isEqualTo(Severity.INFO);
            assertThat(f.relativeDelta()).isCloseTo(-0.75, org.assertj.core.api.Assertions.within(0.01));
        });
    }

    @Test
    void cpuShareIsNeverMoreThanAWarning() {
        var base = runs(5, i -> new Run().frame(MetricId.CPU_SAMPLES_SHARE, MAPPER, 0.10 + 0.001 * i));
        var head = runs(5, i -> new Run().frame(MetricId.CPU_SAMPLES_SHARE, MAPPER, 0.60 + 0.001 * i));

        assertThat(compare(base, head).regressions())
                .singleElement()
                .satisfies(f -> assertThat(f.severity()).isEqualTo(Severity.WARNING));
    }

    @Test
    void scenariosOnOneSideOnlyAreAddedOrRemoved() {
        var comparison = engine.compare(
                Map.of("Old.step", runs(5, i -> new Run())), Map.of("New.step", runs(5, i -> new Run())));

        assertThat(comparison.scenarios())
                .extracting(ScenarioComparison::scenario, ScenarioComparison::status)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("New.step", Status.ADDED),
                        org.assertj.core.groups.Tuple.tuple("Old.step", Status.REMOVED));
    }

    @Test
    void tooFewRunsIsInsufficientData() {
        var comparison = compare(
                runs(2, i -> new Run().global(MetricId.SOCKET_OPS, 2)),
                runs(2, i -> new Run().global(MetricId.SOCKET_OPS, 40)));

        assertThat(comparison.hasInsufficientData()).isTrue();
        assertThat(comparison.scenarios().getFirst().status()).isEqualTo(Status.INSUFFICIENT_DATA);
        assertThat(comparison.findings()).isEmpty();
    }

    @Test
    void runsThatCannotReachSignificanceAtTheChosenAlphaAreInsufficientData() {
        var strict = new ComparisonEngine(DiffConfig.defaults().withAlpha(0.01));
        var base = runs(4, i -> new Run().global(MetricId.SOCKET_OPS, 2));
        var head = runs(4, i -> new Run().global(MetricId.SOCKET_OPS, 40));

        var scenario = strict.compare(Map.of(SCENARIO, base), Map.of(SCENARIO, head))
                .scenarios()
                .getFirst();

        assertThat(scenario.status()).isEqualTo(Status.INSUFFICIENT_DATA);
        assertThat(scenario.warnings()).singleElement().asString().contains("smallest possible p-value is 0.029");
    }

    @Test
    void fourRunsPerSideAreEnoughAtTheDefaultAlpha() {
        var base = runs(4, i -> new Run().global(MetricId.SOCKET_OPS, 2));
        var head = runs(4, i -> new Run().global(MetricId.SOCKET_OPS, 40));

        assertThat(compare(base, head).regressions()).hasSize(1);
    }

    @Test
    void idsAreNumberedInReportOrderAcrossScenarios() {
        var base = runs(
                5,
                i -> new Run()
                        .frame(MetricId.ALLOC_BYTES, MAPPER, 80_000 + 100 * i)
                        .frame(MetricId.EXCEPTIONS, REPOSITORY, 0)
                        .global(MetricId.EXCEPTIONS, 0));
        var head = runs(
                5,
                i -> new Run()
                        .frame(MetricId.ALLOC_BYTES, MAPPER, 20_000 + 100 * i)
                        .frame(MetricId.EXCEPTIONS, REPOSITORY, 1)
                        .global(MetricId.EXCEPTIONS, 1));

        var comparison = engine.compare(Map.of("A.step", base, "B.step", base), Map.of("A.step", head, "B.step", head));

        assertThat(comparison.findings()).extracting(Finding::id).containsExactly("F1", "F2", "F3", "F4", "F5", "F6");
        var first = comparison.scenarios().getFirst().findings();
        assertThat(first).extracting(Finding::kind).containsExactly(Kind.REGRESSION, Kind.REGRESSION, Kind.IMPROVEMENT);
        assertThat(first.getFirst().frame()).isEmpty(); // the whole-scenario value comes before frames
        // Same input, same ids.
        assertThat(engine.compare(Map.of("A.step", base, "B.step", base), Map.of("A.step", head, "B.step", head)))
                .isEqualTo(comparison);
    }

    @Test
    void warnsWhenRecordingsLackIterationMarkersOrMetrics() {
        var base = runs(5, i -> new Run().perSecond().missing(MetricId.EXCEPTIONS));
        var head = runs(5, i -> new Run().perSecond());

        var warnings = compare(base, head).scenarios().getFirst().warnings();

        assertThat(warnings).anySatisfy(w -> assertThat(w).contains("per second"));
        assertThat(warnings)
                .anySatisfy(w -> assertThat(w).contains("not recorded").contains("Exceptions"));
    }

    @Test
    void metricsComparedElsewhereInATestSuiteAreNotWarnedAbout() {
        var base = runs(5, i -> new Run().unmeasured(MetricId.EXCEPTIONS, Unmeasured.NOT_PER_TEST));
        var head = runs(5, i -> new Run().unmeasured(MetricId.EXCEPTIONS, Unmeasured.NOT_PER_TEST));

        assertThat(compare(base, head).scenarios().getFirst().warnings()).isEmpty();
    }

    @Test
    void explainsThatAllTestsTotalsGrowWithTheSuite() {
        var base = runs(5, i -> new Run().perRun().unmeasured(MetricId.ALLOC_BYTES, Unmeasured.COMPARED_PER_TEST));
        var head = runs(5, i -> new Run().perRun().unmeasured(MetricId.ALLOC_BYTES, Unmeasured.COMPARED_PER_TEST));

        assertThat(compare(base, head).scenarios().getFirst().warnings())
                .singleElement()
                .asString()
                .contains("adds tests");
    }

    // ------------------------------------------------------------------ builders

    private Comparison compare(List<MetricSnapshot> base, List<MetricSnapshot> head) {
        return engine.compare(Map.of(SCENARIO, base), Map.of(SCENARIO, head));
    }

    private interface RunFactory {
        Run make(int index);
    }

    private static List<MetricSnapshot> runs(int count, RunFactory factory) {
        var list = new ArrayList<MetricSnapshot>();
        for (int i = 0; i < count; i++) {
            list.add(factory.make(i).build());
        }
        return list;
    }

    private static final class Run {
        private final Map<MetricId, Double> globals = new EnumMap<>(MetricId.class);
        private final Map<MetricId, Map<FrameKey, Double>> frames = new EnumMap<>(MetricId.class);
        private final Map<MetricId, Map<FrameKey, FrameKey>> leaves = new EnumMap<>(MetricId.class);
        private final Map<FrameKey, Set<FrameKey>> callers = new HashMap<>();
        private final Map<MetricId, Unmeasured> unmeasured = new EnumMap<>(MetricId.class);
        private Normalization normalization = Normalization.PER_ITERATION;

        Run global(MetricId metric, double value) {
            globals.put(metric, value);
            return this;
        }

        Run frame(MetricId metric, FrameKey frame, double value) {
            frames.computeIfAbsent(metric, m -> new HashMap<>()).put(frame, value);
            return this;
        }

        Run leaf(MetricId metric, FrameKey frame, FrameKey leaf) {
            leaves.computeIfAbsent(metric, m -> new HashMap<>()).put(frame, leaf);
            return this;
        }

        Run caller(FrameKey frame, FrameKey caller) {
            callers.computeIfAbsent(frame, f -> new TreeSet<>()).add(caller);
            return this;
        }

        Run perSecond() {
            normalization = Normalization.PER_SECOND;
            return this;
        }

        Run perRun() {
            normalization = Normalization.PER_RUN;
            return this;
        }

        Run missing(MetricId metric) {
            return unmeasured(metric, Unmeasured.NOT_RECORDED);
        }

        Run unmeasured(MetricId metric, Unmeasured reason) {
            unmeasured.put(metric, reason);
            return this;
        }

        MetricSnapshot build() {
            var meta = new RecordingMeta(
                    Path.of("run.jfr"),
                    new TreeSet<>(Set.of(SCENARIO)),
                    1000,
                    Duration.ofSeconds(5),
                    normalization,
                    "21",
                    "",
                    unmeasured,
                    0);
            for (MetricId metric : MetricId.values()) {
                if (metric.hasGlobal() && !unmeasured.containsKey(metric)) {
                    globals.putIfAbsent(metric, 0.0);
                }
            }
            return new MetricSnapshot(meta, globals, frames, leaves, callers);
        }
    }
}
