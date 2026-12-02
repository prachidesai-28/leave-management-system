package com.hrp.platform.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

import static org.assertj.core.api.Assertions.*;

/** Exercises the Gemini adapter's wire format against a local fake of the generateContent endpoint. */
class GeminiProviderTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;
    private final List<JsonNode> requests = new ArrayList<>();
    private final List<String> apiKeys = new ArrayList<>();
    private final Deque<Object[]> replies = new ArrayDeque<>(); // {status, body}

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            requests.add(mapper.readTree(ex.getRequestBody()));
            apiKeys.add(ex.getRequestHeaders().getFirst("x-goog-api-key"));
            Object[] r = replies.isEmpty() ? new Object[]{500, "{}"} : replies.pollFirst();
            byte[] out = ((String) r[1]).getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders((int) r[0], out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private AiProvider.Session session(List<AiProvider.ToolSpec> tools) {
        GeminiProvider p = new GeminiProvider(mapper, "http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta/models/");
        return p.start(new AiProvider.SessionSpec("AIza-test-key", "gemini-2.5-flash", null, "You are a test.", tools, 512, Duration.ofSeconds(5)));
    }

    private static final AiProvider.ToolSpec BALANCE_TOOL = new AiProvider.ToolSpec("get_my_leave_balance", "Get balances",
            Map.of("type", "object", "properties", Map.of("year", Map.of("type", "integer")), "required", List.of(), "additionalProperties", false));

    @Test
    void functionCallingRoundTrip() {
        replies.add(new Object[]{200, """
                {"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"name":"get_my_leave_balance","args":{"year":2026}},"thoughtSignature":"sig-1"}]},
                 "finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":40,"candidatesTokenCount":7}}"""});
        replies.add(new Object[]{200, """
                {"candidates":[{"content":{"role":"model","parts":[{"text":"You have 12 CL days."}]},"finishReason":"STOP"}],
                 "usageMetadata":{"promptTokenCount":60,"candidatesTokenCount":9}}"""});

        AiProvider.Session s = session(List.of(BALANCE_TOOL));
        AiProvider.Turn first = s.sendUser("How much leave do I have?");
        assertThat(first.stop()).isEqualTo(AiProvider.Stop.TOOL_USE);
        assertThat(first.toolCalls()).singleElement().satisfies(c -> {
            assertThat(c.name()).isEqualTo("get_my_leave_balance");
            assertThat(c.inputJson()).contains("\"year\":2026");
        });
        assertThat(first.inputTokens()).isEqualTo(40);

        AiProvider.Turn second = s.sendToolResults(List.of(new AiProvider.ToolResult(first.toolCalls().get(0).id(), "{\"CL\":12}", false)));
        assertThat(second.stop()).isEqualTo(AiProvider.Stop.END);
        assertThat(second.text()).isEqualTo("You have 12 CL days.");

        // Request shape: key in header (never in URL), system instruction, tools without additionalProperties.
        assertThat(apiKeys).containsOnly("AIza-test-key");
        JsonNode req1 = requests.get(0);
        assertThat(req1.path("systemInstruction").path("parts").get(0).path("text").asText()).isEqualTo("You are a test.");
        JsonNode decl = req1.path("tools").get(0).path("functionDeclarations").get(0);
        assertThat(decl.path("name").asText()).isEqualTo("get_my_leave_balance");
        assertThat(decl.path("parameters").has("additionalProperties")).isFalse();
        assertThat(req1.path("generationConfig").path("maxOutputTokens").asInt()).isEqualTo(512);

        // Second request replays the model turn unchanged (incl. thought signature) and answers with a functionResponse.
        JsonNode contents = requests.get(1).path("contents");
        assertThat(contents).hasSize(3);
        assertThat(contents.get(1).path("role").asText()).isEqualTo("model");
        assertThat(contents.get(1).path("parts").get(0).path("thoughtSignature").asText()).isEqualTo("sig-1");
        JsonNode fr = contents.get(2).path("parts").get(0).path("functionResponse");
        assertThat(fr.path("name").asText()).isEqualTo("get_my_leave_balance");
        assertThat(fr.path("response").path("result").asText()).isEqualTo("{\"CL\":12}");
    }

    @Test
    void safetyBlocksMapToRefusal() {
        replies.add(new Object[]{200, "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}"});
        assertThat(session(List.of()).sendUser("x").stop()).isEqualTo(AiProvider.Stop.REFUSAL);
        replies.add(new Object[]{200, "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"\"}]},\"finishReason\":\"SAFETY\"}]}"});
        assertThat(session(List.of()).sendUser("x").stop()).isEqualTo(AiProvider.Stop.REFUSAL);
    }

    @Test
    void httpErrorsMapToProviderExceptions() {
        replies.add(new Object[]{400, "{\"error\":{\"message\":\"API key not valid\"}}"});
        replies.add(new Object[]{403, "{}"});
        replies.add(new Object[]{429, "{}"});
        assertThatThrownBy(() -> session(List.of()).sendUser("x")).isInstanceOf(ProviderException.class)
                .satisfies(e -> assertThat(((ProviderException) e).kind()).isEqualTo(ProviderException.Kind.UNAVAILABLE));
        assertThatThrownBy(() -> session(List.of()).sendUser("x"))
                .satisfies(e -> assertThat(((ProviderException) e).kind()).isEqualTo(ProviderException.Kind.AUTH));
        assertThatThrownBy(() -> session(List.of()).sendUser("x"))
                .satisfies(e -> assertThat(((ProviderException) e).kind()).isEqualTo(ProviderException.Kind.RATE_LIMITED));
    }

    @Test
    void notFoundCarriesTheProvidersMessage() {
        replies.add(new Object[]{404, "{\"error\":{\"code\":404,\"message\":\"models/gemini-old is not found for API version v1beta\",\"status\":\"NOT_FOUND\"}}"});
        assertThatThrownBy(() -> session(List.of()).sendUser("x"))
                .satisfies(e -> {
                    assertThat(((ProviderException) e).kind()).isEqualTo(ProviderException.Kind.NOT_FOUND);
                    assertThat(e.getMessage()).contains("HTTP 404").contains("models/gemini-old is not found");
                });
    }

    @Test
    void listsOnlyChatCapableModels() {
        replies.add(new Object[]{200, """
                {"models":[
                  {"name":"models/gemini-flash-latest","supportedGenerationMethods":["generateContent","countTokens"]},
                  {"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]},
                  {"name":"models/gemini-pro-latest","supportedGenerationMethods":["generateContent"]}]}"""});
        GeminiProvider p = new GeminiProvider(mapper, "http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta/models/");
        assertThat(p.listModels("AIza-test-key", null, Duration.ofSeconds(5))).containsExactly("gemini-flash-latest", "gemini-pro-latest");
        assertThat(apiKeys).containsOnly("AIza-test-key");
    }

    @Test
    void rejectsSuspiciousModelNamesAndMissingKey() {
        GeminiProvider p = new GeminiProvider(mapper);
        assertThatThrownBy(() -> p.start(new AiProvider.SessionSpec("k", "../evil", null, "s", List.of(), 10, Duration.ofSeconds(1))))
                .isInstanceOf(ProviderException.class);
        assertThatThrownBy(() -> p.start(new AiProvider.SessionSpec("", "gemini-2.5-flash", null, "s", List.of(), 10, Duration.ofSeconds(1))))
                .isInstanceOf(ProviderException.class);
    }
}
