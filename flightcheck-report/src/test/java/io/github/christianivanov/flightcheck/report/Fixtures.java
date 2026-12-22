package io.github.christianivanov.flightcheck.report;

import io.github.christianivanov.flightcheck.attrib.Attribution;
import io.github.christianivanov.flightcheck.attrib.AttributionKind;
import io.github.christianivanov.flightcheck.attrib.CodeHunk;
import io.github.christianivanov.flightcheck.core.FrameKey;
import io.github.christianivanov.flightcheck.core.MetricId;
import io.github.christianivanov.flightcheck.diff.Comparison;
import io.github.christianivanov.flightcheck.diff.DiffConfig;
import io.github.christianivanov.flightcheck.diff.Finding;
import io.github.christianivanov.flightcheck.diff.Finding.Kind;
import io.github.christianivanov.flightcheck.diff.ScenarioComparison;
import io.github.christianivanov.flightcheck.diff.ScenarioComparison.Status;
import io.github.christianivanov.flightcheck.diff.Severity;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** A comparison covering every case a report has to render. */
final class Fixtures {

    static final FrameKey REPOSITORY =
            new FrameKey("com.acme.fixtures.FixtureRepository", "findUpcoming", "(Ljava/lang/String;)Ljava/util/List;");
    static final FrameKey CONTROLLER =
            new FrameKey("com.acme.fixtures.FixtureController", "upcoming", "(Ljava/lang/String;)Ljava/util/List;");
    static final FrameKey MAPPER = new FrameKey(
            "com.acme.fixtures.OddsMapper", "toDto", "(Lcom/acme/fixtures/Odds;)Lcom/acme/fixtures/OddsDto;");
    static final FrameKey SOCKET_WRITE = new FrameKey("sun.nio.ch.NioSocketImpl", "write", "([BII)V");
    static final FrameKey STRING_BUILDER =
            new FrameKey("java.lang.StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;");

    static final ReportContext CONTEXT =
            new ReportContext("0.1.0", "main", "PR #42", "OpenJDK 64-Bit Server VM (21.0.5+11-LTS)");

    private Fixtures() {}

    static Comparison mixed() {
        var nPlusOneGlobal = new Finding(
                "F1",
                "UpcomingFixturesScenario.listUpcoming",
                Kind.REGRESSION,
                Severity.CRITICAL,
                MetricId.SOCKET_OPS,
                Optional.empty(),
                Optional.empty(),
                Set.of(),
                List.of(4.0, 4.0, 4.0, 4.0, 4.0),
                List.of(42.0, 42.0, 42.0, 42.0, 42.0),
                4,
                42,
                2.0 / 252,
                0.0238095238);
        var nPlusOneFrame = new Finding(
                "F2",
                "UpcomingFixturesScenario.listUpcoming",
                Kind.REGRESSION,
                Severity.CRITICAL,
                MetricId.SOCKET_OPS,
                Optional.of(REPOSITORY),
                Optional.of(SOCKET_WRITE),
                Set.of(CONTROLLER),
                List.of(2.0, 2.0, 2.0, 2.0, 2.0),
                List.of(40.0, 40.0, 40.0, 40.0, 40.0),
                2,
                40,
                2.0 / 252,
                0.0238095238);
        var allocation = new Finding(
                "F3",
                "UpcomingFixturesScenario.listUpcoming",
                Kind.REGRESSION,
                Severity.WARNING,
                MetricId.ALLOC_BYTES,
                Optional.of(MAPPER),
                Optional.of(STRING_BUILDER),
                Set.of(CONTROLLER),
                List.of(20480.0, 20700.0, 20100.0, 20900.0, 20400.0),
                List.of(24600.0, 24800.0, 24500.0, 25100.0, 24700.0),
                20480,
                24700,
                2.0 / 252,
                0.0238095238);
        var improvement = new Finding(
                "F4",
                "UpcomingFixturesScenario.listUpcoming",
                Kind.IMPROVEMENT,
                Severity.INFO,
                MetricId.EXCEPTIONS,
                Optional.empty(),
                Optional.empty(),
                Set.of(),
                List.of(2.0, 2.0, 2.0, 2.0, 2.0),
                List.of(0.0, 0.0, 0.0, 0.0, 0.0),
                2,
                0,
                2.0 / 252,
                0.0238095238);
        return new Comparison(
                List.of(
                        new ScenarioComparison(
                                "FixtureDetailScenario.detail", Status.COMPARED, 5, 5, List.of(), List.of()),
                        new ScenarioComparison(
                                "OddsUpdateScenario.update",
                                Status.INSUFFICIENT_DATA,
                                2,
                                5,
                                List.of(),
                                List.of("needs at least 3 runs per side, has 2 base and 5 head")),
                        new ScenarioComparison("SettlementScenario.settle", Status.ADDED, 0, 5, List.of(), List.of()),
                        new ScenarioComparison(
                                "UpcomingFixturesScenario.listUpcoming",
                                Status.COMPARED,
                                5,
                                5,
                                List.of(nPlusOneGlobal, nPlusOneFrame, allocation, improvement),
                                List.of())),
                DiffConfig.defaults());
    }

    /** F2 changed directly, F3 called by changed code. */
    static Map<String, Attribution> mixedAttributions() {
        var repository = new Attribution(
                AttributionKind.DIRECT,
                Optional.of(new Attribution.Location("src/main/java/com/acme/fixtures/FixtureRepository.java", 31, 42)),
                List.of("FixtureRepository.findUpcoming"),
                List.of(new CodeHunk("src/main/java/com/acme/fixtures/FixtureRepository.java", 33, 39, """
                         List<Fixture> findUpcoming(String league) {
                             var fixtures = jdbc.query(UPCOMING, MAPPER, league);
                        -    return withOdds(fixtures);
                        +    for (var fixture : fixtures) {
                        +        fixture.setOdds(jdbc.query(ODDS, ODDS_MAPPER, fixture.id()));
                        +    }
                        +    return fixtures;
                         }""")));
        var mapper = new Attribution(
                AttributionKind.CALLEE,
                Optional.of(new Attribution.Location("src/main/java/com/acme/fixtures/OddsMapper.java", 12, 20)),
                List.of("FixtureController.upcoming"),
                List.of());
        return Map.of("F2", repository, "F3", mapper);
    }

    static Explanations explanations() {
        var nPlusOne = new Explanation(
                List.of("F1", "F2"),
                "The odds are now queried inside the loop, one query per fixture (an N+1).",
                "Load them all in one query, as `withOdds` did.",
                Optional.of("hunk:FixtureRepository.java:33-39"));
        return new Explanations("a-model", List.of(nPlusOne), 1);
    }

    static Comparison clean() {
        return new Comparison(
                List.of(
                        new ScenarioComparison(
                                "FixtureDetailScenario.detail", Status.COMPARED, 5, 5, List.of(), List.of()),
                        new ScenarioComparison(
                                "UpcomingFixturesScenario.listUpcoming",
                                Status.COMPARED,
                                5,
                                5,
                                List.of(),
                                List.of("some recordings have no iteration markers: values are per second, "
                                        + "which is only fair if both sides ran the same load for the same time"))),
                DiffConfig.defaults());
    }
}
