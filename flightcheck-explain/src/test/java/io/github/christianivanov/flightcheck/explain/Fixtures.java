package io.github.christianivanov.flightcheck.explain;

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

/** A pull request that turned one query into an N+1. */
final class Fixtures {

    static final String HUNK = "hunk:FixtureService.java:15-20";

    static final Map<String, Attribution> ATTRIBUTIONS = Map.of(
            "F2",
            new Attribution(
                    AttributionKind.DIRECT,
                    Optional.empty(),
                    List.of("FixtureService.upcoming"),
                    List.of(new CodeHunk("src/main/java/com/acme/FixtureService.java", 15, 20, """
                            -    return fixtures.findUpcoming(league);
                            +    return fixtures.findByLeague(league);"""))));

    /** The cause itself is in an interface, which never shows up on a stack. */
    static final String DIFF = """
            --- a/src/main/java/com/acme/FixtureRepository.java
            +++ b/src/main/java/com/acme/FixtureRepository.java
            -    @Query("select f from Fixture f join fetch f.odds where f.league = :league")
            -    List<Fixture> findUpcoming(String league);
            +    List<Fixture> findByLeague(String league);
            """;

    /** What a model that did well answers. */
    static final String GOOD_ANSWER = """
            {"explanations": [{
              "findings": ["F1", "F2"],
              "code": "hunk:FixtureService.java:15-20",
              "cause": "`FixtureService.upcoming` loads the odds one by one, an N+1: 36 operations became 196.",
              "suggestion": "Fetch the odds with `Repo.findWithOdds`, or set a batch size with `@BatchSize(50)`."
            }]}""";

    private Fixtures() {}

    static Comparison regression() {
        var total = socketOperations("F1", Optional.empty());
        var method = socketOperations(
                "F2", Optional.of(new FrameKey("com.acme.FixtureService", "upcoming", "()Ljava/util/List;")));
        return comparison(List.of(total, method));
    }

    static Comparison clean() {
        return comparison(List.of());
    }

    private static Comparison comparison(List<Finding> findings) {
        var scenario = new ScenarioComparison("FixtureTest.lists", Status.COMPARED, 6, 6, findings, List.of());
        return new Comparison(List.of(scenario), DiffConfig.defaults());
    }

    private static Finding socketOperations(String id, Optional<FrameKey> frame) {
        return new Finding(
                id,
                "FixtureTest.lists",
                Kind.REGRESSION,
                Severity.CRITICAL,
                MetricId.SOCKET_OPS,
                frame,
                Optional.empty(),
                Set.of(),
                List.of(36.0),
                List.of(196.0),
                36,
                196,
                0.002,
                0.003);
    }
}
