package com.hrp.platform.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

/** Google Gemini adapter (generateContent REST API with function calling). */
@Component
public class GeminiProvider implements AiProvider {

    static final String BASE = "https://generativelanguage.googleapis.com/v1beta/models/";
    private final ObjectMapper mapper;
    private final String base;

    @org.springframework.beans.factory.annotation.Autowired
    public GeminiProvider(ObjectMapper mapper) {
        this(mapper, BASE);
    }

    /** Endpoint override for tests only; production always uses the fixed Google endpoint. */
    GeminiProvider(ObjectMapper mapper, String base) {
        this.mapper = mapper;
        this.base = base;
    }

    @Override
    public String id() {
        return "GEMINI";
    }

    @Override
    public Session start(SessionSpec spec) {
        if (spec.apiKey() == null || spec.apiKey().isBlank()) throw new ProviderException(ProviderException.Kind.NOT_CONFIGURED, "No API key configured");
        if (!spec.model().matches("^[a-zA-Z0-9.\\-]+$")) throw new ProviderException(ProviderException.Kind.NOT_CONFIGURED, "Invalid model name");
        return new GeminiSession(spec);
    }

    @Override
    public List<String> listModels(String apiKey, String baseUrl, Duration timeout) {
        if (apiKey == null || apiKey.isBlank()) throw new ProviderException(ProviderException.Kind.NOT_CONFIGURED, "No API key configured");
        JsonNode res = HttpJson.get(mapper, base.replaceAll("/+$", "") + "?pageSize=1000", Map.of("x-goog-api-key", apiKey), timeout);
        List<String> out = new ArrayList<>();
        for (JsonNode m : res.path("models")) {
            boolean chat = false;
            for (JsonNode method : m.path("supportedGenerationMethods")) chat |= "generateContent".equals(method.asText());
            String name = m.path("name").asText("").replaceFirst("^models/", "");
            if (chat && name.matches("^[a-zA-Z0-9.\\-]+$")) out.add(name);
        }
        return out;
    }

    /** Gemini accepts an OpenAPI subset: drop keys it rejects (e.g. additionalProperties). */
    @SuppressWarnings("unchecked")
    private Object clean(Object schema) {
        if (schema instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            ((Map<String, Object>) m).forEach((k, v) -> {
                if (!k.equals("additionalProperties")) out.put(k, clean(v));
            });
            return out;
        }
        if (schema instanceof List<?> l) return l.stream().map(this::clean).toList();
        return schema;
    }

    private final class GeminiSession implements Session {
        private final SessionSpec spec;
        private final ArrayNode contents = mapper.createArrayNode();
        private final Map<String, String> callNames = new HashMap<>();
        private int callSeq;

        GeminiSession(SessionSpec spec) {
            this.spec = spec;
        }

        @Override
        public Turn sendUser(String text) {
            contents.addObject().put("role", "user").putArray("parts").addObject().put("text", text);
            return call();
        }

        @Override
        public Turn sendToolResults(List<ToolResult> results) {
            ArrayNode parts = contents.addObject().put("role", "user").putArray("parts");
            for (ToolResult r : results) {
                ObjectNode fr = parts.addObject().putObject("functionResponse");
                fr.put("name", callNames.getOrDefault(r.toolCallId(), "tool"));
                ObjectNode response = fr.putObject("response");
                response.put(r.isError() ? "error" : "result", r.content());
            }
            return call();
        }

        private Turn call() {
            ObjectNode body = mapper.createObjectNode();
            body.putObject("systemInstruction").putArray("parts").addObject().put("text", spec.system());
            body.set("contents", contents);
            if (!spec.tools().isEmpty()) {
                ArrayNode decls = body.putArray("tools").addObject().putArray("functionDeclarations");
                for (ToolSpec t : spec.tools()) {
                    ObjectNode d = decls.addObject().put("name", t.name()).put("description", t.description());
                    d.set("parameters", mapper.valueToTree(clean(t.inputSchema())));
                }
            }
            body.putObject("generationConfig").put("maxOutputTokens", spec.maxOutputTokens());
            String url = base + URLEncoder.encode(spec.model(), StandardCharsets.UTF_8) + ":generateContent";
            JsonNode res = HttpJson.post(mapper, url, Map.of("x-goog-api-key", spec.apiKey()), body, spec.timeout());
            JsonNode candidate = res.path("candidates").path(0);
            JsonNode content = candidate.path("content");
            if (content.isMissingNode()) {
                String block = res.path("promptFeedback").path("blockReason").asText("");
                if (!block.isEmpty()) return new Turn("", List.of(), Stop.REFUSAL, 0, 0);
                throw new ProviderException(ProviderException.Kind.INVALID_RESPONSE, "Malformed provider response");
            }
            // Keep the model turn exactly as returned (including any thought signatures).
            ObjectNode modelTurn = content.deepCopy();
            modelTurn.put("role", "model");
            contents.add(modelTurn);
            StringBuilder text = new StringBuilder();
            List<ToolCall> calls = new ArrayList<>();
            for (JsonNode part : content.path("parts")) {
                if (part.has("text") && !part.path("thought").asBoolean(false)) text.append(part.path("text").asText());
                if (part.has("functionCall")) {
                    String id = "call_" + (++callSeq);
                    String name = part.path("functionCall").path("name").asText();
                    callNames.put(id, name);
                    calls.add(new ToolCall(id, name, part.path("functionCall").path("args").toString()));
                }
            }
            String finish = candidate.path("finishReason").asText("STOP");
            Stop stop = !calls.isEmpty() ? Stop.TOOL_USE : switch (finish) {
                case "MAX_TOKENS" -> Stop.MAX_TOKENS;
                case "SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII" -> Stop.REFUSAL;
                default -> Stop.END;
            };
            JsonNode usage = res.path("usageMetadata");
            return new Turn(text.toString(), calls, stop, usage.path("promptTokenCount").asLong(0), usage.path("candidatesTokenCount").asLong(0));
        }
    }
}
