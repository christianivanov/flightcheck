package io.github.christianivanov.flightcheck.explain;

import dev.langchain4j.model.anthropic.AnthropicChatModel;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.ollama.OllamaChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Function;

/** Who runs the LLM. Lower case on purpose: these are the values users type after {@code --explain}. */
public enum Provider {
    anthropic("ANTHROPIC_API_KEY", "https://api.anthropic.com/v1/", "claude-opus-5-6") {
        @Override
        ChatModel connect(String baseUrl, String apiKey, String model) {
            return AnthropicChatModel.builder()
                    .baseUrl(baseUrl)
                    .apiKey(apiKey)
                    .modelName(model)
                    .maxTokens(MAX_OUTPUT_TOKENS)
                    .timeout(TIMEOUT)
                    .build();
        }
    },
    openai("OPENAI_API_KEY", "https://api.openai.com/v1/", null) {
        @Override
        ChatModel connect(String baseUrl, String apiKey, String model) {
            return OpenAiChatModel.builder()
                    .baseUrl(baseUrl)
                    .apiKey(apiKey)
                    .modelName(model)
                    .maxCompletionTokens(MAX_OUTPUT_TOKENS)
                    .strictJsonSchema(true)
                    .timeout(TIMEOUT)
                    .build();
        }
    },
    /** Runs on your own machine: nothing leaves it, and there is no key. */
    ollama(null, "http://localhost:11434", null) {
        @Override
        ChatModel connect(String baseUrl, String apiKey, String model) {
            return OllamaChatModel.builder()
                    .baseUrl(baseUrl)
                    .modelName(model)
                    // Ollama silently cuts prompts longer than its small default context.
                    .numCtx(OLLAMA_CONTEXT_TOKENS)
                    .timeout(TIMEOUT)
                    .build();
        }
    };

    /** Overrides where Ollama listens; a different machine or port than the default. */
    static final String OLLAMA_URL_ENV = "OLLAMA_BASE_URL";

    /** Includes the model's own reasoning, so it is far more than the answer needs. */
    private static final int MAX_OUTPUT_TOKENS = 16_000;

    private static final int OLLAMA_CONTEXT_TOKENS = 16_384;
    private static final Duration TIMEOUT = Duration.ofMinutes(3);

    private final String apiKeyEnv;
    private final String defaultUrl;
    private final String defaultModel;

    Provider(String apiKeyEnv, String defaultUrl, String defaultModel) {
        this.apiKeyEnv = apiKeyEnv;
        this.defaultUrl = defaultUrl;
        this.defaultModel = defaultModel;
    }

    abstract ChatModel connect(String baseUrl, String apiKey, String model);

    /**
     * An explainer that asks this provider. Makes no request yet.
     *
     * @param model       name of the model, or empty for the provider's default
     * @param environment environment lookup, for the API key
     * @throws IllegalArgumentException if the model or the API key is missing, saying which
     */
    public Explainer explainer(Optional<String> model, Function<String, String> environment) {
        String modelName = model.or(() -> Optional.ofNullable(defaultModel))
                .orElseThrow(() -> new IllegalArgumentException("--explain " + name() + " needs --explain-model"));
        return new Explainer(connect(url(environment), apiKey(environment), modelName), modelName);
    }

    private String url(Function<String, String> environment) {
        String given = this == ollama ? environment.apply(OLLAMA_URL_ENV) : null;
        return given == null || given.isBlank() ? defaultUrl : given;
    }

    private String apiKey(Function<String, String> environment) {
        if (apiKeyEnv == null) {
            return null;
        }
        String key = environment.apply(apiKeyEnv);
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("--explain " + name() + " needs the environment variable " + apiKeyEnv);
        }
        return key;
    }
}
