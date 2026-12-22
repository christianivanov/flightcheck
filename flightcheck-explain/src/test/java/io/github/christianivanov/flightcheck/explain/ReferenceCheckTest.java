package io.github.christianivanov.flightcheck.explain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.christianivanov.flightcheck.report.Explanation;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ReferenceCheckTest {

    private final ReferenceCheck check =
            new ReferenceCheck(Prompt.about(Fixtures.regression(), Fixtures.ATTRIBUTIONS, Fixtures.DIFF));

    @ParameterizedTest
    @ValueSource(
            strings = {
                "An N+1: one query per fixture.",
                "`FixtureService.upcoming` went from 36 to 196 operations, +444 %.",
                "`FixtureService.upcoming()` calls `findByLeague`."
            })
    void acceptsWhatIsInTheFindingsAndTheDiff(String cause) {
        assertThat(check.passes(explanation(List.of("F1"), Fixtures.HUNK, cause, "Join.")))
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "`OrderService.place` is called in a loop.",
                "It now makes 19 operations.",
                "It is 5 % slower.",
                "It takes 3.5 times as long."
            })
    void rejectsMethodsAndFiguresItWasNeverShown(String cause) {
        assertThat(check.passes(explanation(List.of("F1"), Fixtures.HUNK, cause, "Join.")))
                .isFalse();
    }

    @Test
    void rejectsUnknownFindingsAndCode() {
        assertThat(check.passes(explanation(List.of("F1", "F9"), Fixtures.HUNK, "Why.", "Join.")))
                .isFalse();
        assertThat(check.passes(explanation(List.of(), Fixtures.HUNK, "Why.", "Join.")))
                .isFalse();
        assertThat(check.passes(explanation(List.of("F1"), "hunk:Other.java:1-2", "Why.", "Join.")))
                .isFalse();
    }

    @Test
    void aSuggestionMayNameNewCodeButNotPromiseFigures() {
        assertThat(check.passes(explanation(List.of("F1"), Fixtures.HUNK, "Why.", "Add `Repo.findAll(50)`.")))
                .isTrue();
        assertThat(check.passes(explanation(List.of("F1"), Fixtures.HUNK, "Why.", "Saves 90 % of them.")))
                .isFalse();
    }

    private static Explanation explanation(List<String> findings, String code, String cause, String suggestion) {
        return new Explanation(findings, cause, suggestion, Optional.of(code));
    }
}
