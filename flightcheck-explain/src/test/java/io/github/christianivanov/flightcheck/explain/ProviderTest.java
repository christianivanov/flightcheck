package io.github.christianivanov.flightcheck.explain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Checks what goes over the wire, and that each provider's answer is understood, against a local server. */
class ProviderTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String QUOTED_ANSWER = quoted(Fixtures.GOOD_ANSWER);

    private HttpServer server;
    private String path;
    private Map<String, List<String>> headers;
    private JsonNode request;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void anthropic() throws Exception {
        respondWith("""
                {"id": "msg_1", "type": "message", "role": "assistant", "model": "a-model", "stop_reason": "end_turn",
                 "content": [{"type": "text", "text": %s}], "usage": {"input_tokens": 1, "output_tokens": 1}}
                """.formatted(QUOTED_ANSWER));

        assertThatItExplains(Provider.anthropic, "/v1/");

        assertThat(path).isEqualTo("/v1/messages");
        assertThat(headers.get("X-api-key")).containsExactly("a-key");
        assertThat(request.at("/output_config/format/type").asText()).isEqualTo("json_schema");
        assertThat(request.at("/max_tokens").asInt()).isEqualTo(16_000);
        // Current Claude models reject requests that set these.
        assertThat(request.has("temperature")).isFalse();
        assertThat(request.has("top_p")).isFalse();
        assertThat(request.has("thinking")).isFalse();
    }

    @Test
    void openai() throws Exception {
        respondWith("""
                {"id": "1", "object": "chat.completion", "model": "a-model", "choices": [{"index": 0,
                 "message": {"role": "assistant", "content": %s}, "finish_reason": "stop"}]}
                """.formatted(QUOTED_ANSWER));

        assertThatItExplains(Provider.openai, "/v1/");

        assertThat(path).isEqualTo("/v1/chat/completions");
        assertThat(headers.get("Authorization")).containsExactly("Bearer a-key");
        assertThat(request.at("/response_format/type").asText()).isEqualTo("json_schema");
        assertThat(request.at("/response_format/json_schema/strict").asBoolean())
                .isTrue();
    }

    @Test
    void ollama() throws Exception {
        respondWith("""
                {"model": "a-model", "message": {"role": "assistant", "content": %s}, "done": true, "done_reason": "stop"}
                """.formatted(QUOTED_ANSWER));

        assertThatItExplains(Provider.ollama, "");

        assertThat(path).isEqualTo("/api/chat");
        assertThat(request.at("/format/type").asText()).isEqualTo("object");
        assertThat(request.at("/options/num_ctx").asInt()).isEqualTo(16_384);
    }

    @Test
    void saysWhatIsMissing() {
        assertThatThrownBy(() -> Provider.anthropic.explainer(Optional.empty(), name -> null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ANTHROPIC_API_KEY");
        assertThatThrownBy(() -> Provider.ollama.explainer(Optional.empty(), name -> null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("--explain-model");
    }

    // ------------------------------------------------------------------ helpers

    private void assertThatItExplains(Provider provider, String basePath) throws Exception {
        String url = "http://localhost:" + server.getAddress().getPort() + basePath;
        var explainer = new Explainer(provider.connect(url, "a-key", "a-model"), "a-model");

        var explanations = explainer.explain(Fixtures.regression(), Fixtures.ATTRIBUTIONS, Fixtures.DIFF);

        assertThat(explanations.accepted()).hasSize(1);
        assertThat(request.at("/model").asText()).isEqualTo("a-model");
        assertThat(request.toString()).contains("FixtureService.upcoming").contains(Fixtures.HUNK);
    }

    private void respondWith(String body) {
        server.createContext("/", exchange -> {
            remember(exchange);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
    }

    private void remember(HttpExchange exchange) throws IOException {
        path = exchange.getRequestURI().getPath();
        headers = Map.copyOf(exchange.getRequestHeaders());
        request = JSON.readTree(exchange.getRequestBody());
    }

    private static String quoted(String text) {
        return JSON.valueToTree(text).toString();
    }
}
