package io.github.christianivanov.flightcheck.explain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.FinishReason;
import io.github.christianivanov.flightcheck.report.Explanations;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class ExplainerTest {

    @Test
    void explainsFindingsThatShareACauseTogether() throws Exception {
        var explanations = explain(() -> answer(Fixtures.GOOD_ANSWER, FinishReason.STOP));

        assertThat(explanations.model()).isEqualTo("a-model");
        assertThat(explanations.rejected()).isZero();
        assertThat(explanations.accepted()).singleElement().satisfies(explanation -> {
            assertThat(explanation.findingIds()).containsExactly("F1", "F2");
            assertThat(explanation.codeReference()).contains(Fixtures.HUNK);
        });
    }

    @Test
    void leavesOutAnExplanationThatCitesSomethingMadeUp() throws Exception {
        var explanations = explain(() -> answer(Fixtures.GOOD_ANSWER.replace("\"F2\"", "\"F7\""), FinishReason.STOP));

        assertThat(explanations.accepted()).isEmpty();
        assertThat(explanations.rejected()).isEqualTo(1);
    }

    @Test
    void asksNothingWhenThereIsNothingToExplain() throws Exception {
        var explainer = new Explainer(
                model(() -> {
                    throw new AssertionError("no request expected");
                }),
                "a-model");

        assertThat(explainer
                        .explain(Fixtures.clean(), Fixtures.ATTRIBUTIONS, Fixtures.DIFF)
                        .accepted())
                .isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = FinishReason.class,
            names = {"LENGTH", "CONTENT_FILTER", "OTHER"})
    void doesNotTrustAnUnfinishedAnswer(FinishReason reason) {
        assertThatThrownBy(() -> explain(() -> answer(Fixtures.GOOD_ANSWER, reason)))
                .isInstanceOf(ExplanationFailedException.class)
                .hasMessageContaining("did not finish");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Sorry, I can't.", "null", "{}", "{\"explanations\": [{\"findings\": [\"F1\"]}]}"})
    void reportsAnAnswerInAnotherFormat(String text) {
        assertThatThrownBy(() -> explain(() -> answer(text, FinishReason.STOP)))
                .isInstanceOf(ExplanationFailedException.class);
    }

    @Test
    void reportsAFailedRequest() {
        assertThatThrownBy(() -> explain(() -> {
                    throw new IllegalStateException("connection refused");
                }))
                .isInstanceOf(ExplanationFailedException.class)
                .hasMessageContaining("connection refused");
    }

    @Test
    void sendsTheFindingsAndTheDiff() {
        var prompt = Prompt.about(Fixtures.regression(), Fixtures.ATTRIBUTIONS, Fixtures.DIFF);

        assertThat(prompt.text())
                .contains("F1 (critical) FixtureTest.lists: Socket ops in whole scenario, 36 → 196 (+444 %)")
                .contains("F2 (critical) FixtureTest.lists: Socket ops in FixtureService.upcoming")
                .contains("changed here")
                .containsOnlyOnce(Fixtures.HUNK)
                .contains("+    return fixtures.findByLeague(league);")
                .contains("join fetch f.odds");
        assertThat(prompt.hunks()).isEqualTo(Set.of(Fixtures.HUNK));
    }

    @Test
    void cutsAHugeDiffAtALineAndSaysSo() {
        String huge = "+ a line of code\n".repeat(10_000);

        var prompt = Prompt.about(Fixtures.regression(), Fixtures.ATTRIBUTIONS, huge);

        assertThat(prompt.text())
                .hasSizeLessThan(32_000)
                .contains("+ a line of code\n[the rest of the diff was left out");
    }

    private static Explanations explain(Supplier<ChatResponse> response) throws ExplanationFailedException {
        return new Explainer(model(response), "a-model")
                .explain(Fixtures.regression(), Fixtures.ATTRIBUTIONS, Fixtures.DIFF);
    }

    private static ChatResponse answer(String text, FinishReason reason) {
        return ChatResponse.builder()
                .aiMessage(AiMessage.from(text))
                .finishReason(reason)
                .build();
    }

    private static ChatModel model(Supplier<ChatResponse> response) {
        return new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                return response.get();
            }
        };
    }
}
