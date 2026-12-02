package com.hrp.platform.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Adapter for the OpenAI "chat completions" wire format, which Groq, OpenAI and many other providers
 * implement. Instances are created per provider preset (see {@link ProviderConfiguration}).
 */
public class OpenAiCompatibleProvider implements AiProvider {

    private final String id;
    private final String fixedBaseUrl;
    private final ObjectMapper mapper;

    public OpenAiCompatibleProvider(String id, String fixedBaseUrl, ObjectMapper mapper) {
        this.id = id;
        this.fixedBaseUrl = fixedBaseUrl;
        this.mapper = mapper;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public Session start(SessionSpec spec) {
        if (spec.apiKey() == null || spec.apiKey().isBlank()) throw new ProviderException(ProviderException.Kind.NOT_CONFIGURED, "No API key configured");
        String base = fixedBaseUrl != null ? fixedBaseUrl : spec.baseUrl();
        if (base == null || base.isBlank()) throw new ProviderException(ProviderException.Kind.NOT_CONFIGURED, "No base URL configured");
        return new ChatSession(base.replaceAll("/+$", "") + "/chat/completions", spec);
    }

    @Override
    public List<String> listModels(String apiKey, String baseUrl, Duration timeout) {
        if (apiKey == null || apiKey.isBlank()) throw new ProviderException(ProviderException.Kind.NOT_CONFIGURED, "No API key configured");
        String base = fixedBaseUrl != null ? fixedBaseUrl : baseUrl;
        if (base == null || base.isBlank()) throw new ProviderException(ProviderException.Kind.NOT_CONFIGURED, "No base URL configured");
        JsonNode res = HttpJson.get(mapper, base.replaceAll("/+$", "") + "/models", Map.of("Authorization", "Bearer " + apiKey), timeout);
        List<String> out = new ArrayList<>();
        for (JsonNode m : res.path("data")) {
            String id = m.path("id").asText("");
            if (!id.isEmpty()) out.add(id);
        }
        return out;
    }

    private final class ChatSession implements Session {
        private final String url;
        private final SessionSpec spec;
        private final ArrayNode messages;
        private final ArrayNode tools;

        ChatSession(String url, SessionSpec spec) {
            this.url = url;
            this.spec = spec;
            this.messages = mapper.createArrayNode();
            messages.addObject().put("role", "system").put("content", spec.system());
            this.tools = mapper.createArrayNode();
            for (ToolSpec t : spec.tools()) {
                ObjectNode fn = tools.addObject().put("type", "function").putObject("function");
                fn.put("name", t.name()).put("description", t.description());
                fn.set("parameters", mapper.valueToTree(t.inputSchema()));
            }
        }

        @Override
        public Turn sendUser(String text) {
            messages.addObject().put("role", "user").put("content", text);
            return call();
        }

        @Override
        public Turn sendToolResults(List<ToolResult> results) {
            for (ToolResult r : results) {
                messages.addObject().put("role", "tool").put("tool_call_id", r.toolCallId()).put("content", r.content());
            }
            return call();
        }

        private Turn call() {
            ObjectNode body = mapper.createObjectNode();
            body.put("model", spec.model());
            body.put("max_tokens", spec.maxOutputTokens());
            body.set("messages", messages);
            if (!tools.isEmpty()) body.set("tools", tools);
            JsonNode res = HttpJson.post(mapper, url, Map.of("Authorization", "Bearer " + spec.apiKey()), body, spec.timeout());
            JsonNode choice = res.path("choices").path(0);
            JsonNode msg = choice.path("message");
            if (msg.isMissingNode()) throw new ProviderException(ProviderException.Kind.INVALID_RESPONSE, "Malformed provider response");
            // Echo the assistant message back exactly as returned.
            ObjectNode assistant = messages.addObject().put("role", "assistant");
            assistant.put("content", msg.path("content").isTextual() ? msg.path("content").asText() : "");
            List<ToolCall> calls = new ArrayList<>();
            if (msg.path("tool_calls").isArray() && !msg.path("tool_calls").isEmpty()) {
                assistant.set("tool_calls", msg.path("tool_calls"));
                for (JsonNode tc : msg.path("tool_calls")) {
                    calls.add(new ToolCall(tc.path("id").asText(), tc.path("function").path("name").asText(),
                            tc.path("function").path("arguments").asText("{}")));
                }
            }
            String finish = choice.path("finish_reason").asText("");
            Stop stop = !calls.isEmpty() ? Stop.TOOL_USE : switch (finish) {
                case "stop" -> Stop.END;
                case "length" -> Stop.MAX_TOKENS;
                case "content_filter" -> Stop.REFUSAL;
                default -> Stop.END;
            };
            JsonNode usage = res.path("usage");
            return new Turn(msg.path("content").asText(""), calls, stop, usage.path("prompt_tokens").asLong(0),
                    usage.path("completion_tokens").asLong(0));
        }
    }
}
