package io.github.christianivanov.flightcheck.explain;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ResponseFormat;
import dev.langchain4j.model.chat.request.ResponseFormatType;
import dev.langchain4j.model.chat.request.json.JsonArraySchema;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonSchema;
import dev.langchain4j.model.chat.request.json.JsonStringSchema;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.FinishReason;
import io.github.christianivanov.flightcheck.attrib.Attribution;
import io.github.christianivanov.flightcheck.diff.Comparison;
import io.github.christianivanov.flightcheck.report.Explanation;
import io.github.christianivanov.flightcheck.report.Explanations;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Asks an LLM why the findings happened and how to fix them, in one request.
 *
 * <p>The LLM comes after the engine and cannot change what it decided: it gets computed findings,
 * and its answer is text next to them. Whatever it refers to is looked up in what it was given
 * (see {@link ReferenceCheck}).
 */
public final class Explainer {

    /** The answer's layout, which the provider makes the model follow. */
    private record Answer(List<Item> explanations) {
        private record Item(List<String> findings, String code, String cause, String suggestion) {

            boolean isComplete() {
                return findings != null && !findings.contains(null) && cause != null && suggestion != null;
            }
        }

        boolean isComplete() {
            return explanations != null && explanations.stream().allMatch(item -> item != null && item.isComplete());
        }
    }

    private static final ObjectMapper JSON =
            new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private static final ResponseFormat ANSWER_FORMAT = ResponseFormat.builder()
            .type(ResponseFormatType.JSON)
            .jsonSchema(JsonSchema.builder()
                    .name("explanations")
                    .rootElement(JsonObjectSchema.builder()
                            .addProperty(
                                    "explanations",
                                    JsonArraySchema.builder()
                                            .items(explanationSchema())
                                            .build())
                            .required("explanations")
                            .additionalProperties(false)
                            .build())
                    .build())
            .build();

    private final ChatModel model;
    private final String modelName;

    Explainer(ChatModel model, String modelName) {
        this.model = model;
        this.modelName = modelName;
    }

    /**
     * Explains the regressions of {@code comparison}; asks nothing if there are none.
     *
     * @param attributions how findings relate to the pull request's changes, by finding id
     * @param diff         the pull request's diff, empty if not known
     * @throws ExplanationFailedException if no usable answer came back
     */
    public Explanations explain(Comparison comparison, Map<String, Attribution> attributions, String diff)
            throws ExplanationFailedException {
        if (comparison.regressions().isEmpty()) {
            return new Explanations(modelName, List.of(), 0);
        }
        var prompt = Prompt.about(comparison, attributions, diff);
        var explanations = parse(ask(prompt));

        var check = new ReferenceCheck(prompt);
        var byResult = explanations.stream().collect(Collectors.partitioningBy(check::passes));
        return new Explanations(
                modelName, byResult.get(true), byResult.get(false).size());
    }

    private String ask(Prompt prompt) throws ExplanationFailedException {
        var request = ChatRequest.builder()
                .messages(SystemMessage.from(Prompt.INSTRUCTIONS), UserMessage.from(prompt.text()))
                .responseFormat(ANSWER_FORMAT)
                .build();
        ChatResponse response;
        try {
            response = model.chat(request);
        } catch (RuntimeException e) {
            // LangChain4j reports every failure, from a wrong key to a timeout, as an unchecked exception.
            throw new ExplanationFailedException("the request to " + modelName + " failed: " + e.getMessage(), e);
        }
        // Cut short, refused or filtered: what there is of an answer cannot be trusted.
        var finishReason = response.finishReason();
        if (finishReason != null && finishReason != FinishReason.STOP) {
            throw new ExplanationFailedException(modelName + " did not finish its answer (" + finishReason + ")");
        }
        return response.aiMessage().text();
    }

    private List<Explanation> parse(String answer) throws ExplanationFailedException {
        if (answer == null) {
            throw new ExplanationFailedException(modelName + " gave an empty answer");
        }
        Answer parsed;
        try {
            parsed = JSON.readValue(answer, Answer.class);
        } catch (JsonProcessingException e) {
            throw new ExplanationFailedException(modelName + " did not answer in the requested format", e);
        }
        if (parsed == null || !parsed.isComplete()) {
            throw new ExplanationFailedException(modelName + " left out part of the requested format");
        }
        return parsed.explanations().stream().map(Explainer::toExplanation).toList();
    }

    private static Explanation toExplanation(Answer.Item item) {
        var code = Optional.ofNullable(item.code()).filter(reference -> !reference.isBlank());
        return new Explanation(item.findings(), item.cause(), item.suggestion(), code);
    }

    private static JsonObjectSchema explanationSchema() {
        return JsonObjectSchema.builder()
                .addProperty(
                        "findings",
                        JsonArraySchema.builder().items(new JsonStringSchema()).build())
                .addStringProperty("code")
                .addStringProperty("cause")
                .addStringProperty("suggestion")
                .required("findings", "code", "cause", "suggestion")
                .additionalProperties(false)
                .build();
    }
}
