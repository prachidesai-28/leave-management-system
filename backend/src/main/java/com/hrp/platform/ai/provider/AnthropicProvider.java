package com.hrp.platform.ai.provider;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.PermissionDeniedException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.errors.UnauthorizedException;
import com.anthropic.models.messages.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Claude adapter using the official Anthropic Java SDK. */
@Component
public class AnthropicProvider implements AiProvider {

    /** Models that accept the server-side refusal fallback ("fallbacks": "default"). */
    private static final Set<String> FALLBACK_MODELS = Set.of("claude-opus-5-5", "claude-opus-5", "claude-fable-5-1", "claude-sonnet-5-5");

    private final ObjectMapper mapper;
    private final Map<String, AnthropicClient> clients = new ConcurrentHashMap<>();

    public AnthropicProvider(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public String id() {
        return "ANTHROPIC";
    }

    @Override
    public Session start(SessionSpec spec) {
        if (spec.apiKey() == null || spec.apiKey().isBlank()) throw new ProviderException(ProviderException.Kind.NOT_CONFIGURED, "No API key configured");
        AnthropicClient client = clients.computeIfAbsent(Integer.toHexString(spec.apiKey().hashCode()) + ":" + spec.timeout().toMillis(),
                k -> AnthropicOkHttpClient.builder().apiKey(spec.apiKey()).timeout(spec.timeout()).maxRetries(1).build());
        List<ToolUnion> tools = spec.tools().stream().map(this::tool).toList();
        return new ClaudeSession(client, spec, tools);
    }

    @SuppressWarnings("unchecked")
    private ToolUnion tool(ToolSpec t) {
        Tool.InputSchema.Properties.Builder props = Tool.InputSchema.Properties.builder();
        Map<String, Object> properties = (Map<String, Object>) t.inputSchema().getOrDefault("properties", Map.of());
        properties.forEach((k, v) -> props.putAdditionalProperty(k, JsonValue.from(v)));
        List<String> required = (List<String>) t.inputSchema().getOrDefault("required", List.of());
        return ToolUnion.ofTool(Tool.builder()
                .name(t.name())
                .description(t.description())
                .inputSchema(Tool.InputSchema.builder().properties(props.build()).required(required)
                        .putAdditionalProperty("additionalProperties", JsonValue.from(false)).build())
                .build());
    }

    private final class ClaudeSession implements Session {
        private final AnthropicClient client;
        private final SessionSpec spec;
        private final List<ToolUnion> tools;
        private final List<MessageParam> history = new ArrayList<>();

        ClaudeSession(AnthropicClient client, SessionSpec spec, List<ToolUnion> tools) {
            this.client = client;
            this.spec = spec;
            this.tools = tools;
        }

        @Override
        public Turn sendUser(String text) {
            history.add(MessageParam.builder().role(MessageParam.Role.USER).content(text).build());
            return call();
        }

        @Override
        public Turn sendToolResults(List<ToolResult> results) {
            List<ContentBlockParam> blocks = results.stream().map(r -> ContentBlockParam.ofToolResult(ToolResultBlockParam.builder()
                    .toolUseId(r.toolCallId()).content(r.content()).isError(r.isError()).build())).toList();
            // All results for one assistant turn go back in a single user message.
            history.add(MessageParam.builder().role(MessageParam.Role.USER).contentOfBlockParams(blocks).build());
            return call();
        }

        private Turn call() {
            MessageCreateParams.Builder b = MessageCreateParams.builder()
                    .model(spec.model())
                    .maxTokens(spec.maxOutputTokens())
                    .system(spec.system())
                    .messages(history)
                    .tools(tools);
            if (FALLBACK_MODELS.contains(spec.model())) {
                // On a safety decline, the API re-runs the request on a fallback model chosen by refusal category.
                b.putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
                        .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"));
            }
            Message response;
            try {
                response = client.messages().create(b.build());
            } catch (RateLimitException e) {
                throw new ProviderException(ProviderException.Kind.RATE_LIMITED, "Provider rate limit reached", e);
            } catch (UnauthorizedException | PermissionDeniedException e) {
                throw new ProviderException(ProviderException.Kind.AUTH, "Provider rejected the API key", e);
            } catch (AnthropicServiceException e) {
                throw new ProviderException(ProviderException.Kind.UNAVAILABLE, "Provider error HTTP " + e.statusCode(), e);
            } catch (AnthropicIoException e) {
                throw new ProviderException(ProviderException.Kind.TIMEOUT, "Provider unreachable or timed out", e);
            }
            // Append the full assistant content (including thinking blocks) so the loop stays valid.
            history.add(response.toParam());
            StringBuilder text = new StringBuilder();
            List<ToolCall> calls = new ArrayList<>();
            for (ContentBlock block : response.content()) {
                block.text().ifPresent(t -> text.append(t.text()));
                block.toolUse().ifPresent(tu -> calls.add(new ToolCall(tu.id(), tu.name(), json(tu._input()))));
            }
            Stop stop = response.stopReason().map(r -> {
                if (r.equals(StopReason.TOOL_USE)) return Stop.TOOL_USE;
                if (r.equals(StopReason.END_TURN)) return Stop.END;
                if (r.equals(StopReason.MAX_TOKENS)) return Stop.MAX_TOKENS;
                if (r.equals(StopReason.REFUSAL)) return Stop.REFUSAL;
                return Stop.OTHER;
            }).orElse(Stop.OTHER);
            return new Turn(text.toString(), calls, stop, response.usage().inputTokens(), response.usage().outputTokens());
        }

        private String json(JsonValue v) {
            try {
                Object o = v.convert(Object.class);
                return mapper.writeValueAsString(o);
            } catch (Exception e) {
                return "{}";
            }
        }
    }

    static Duration defaultTimeout() {
        return Duration.ofSeconds(60);
    }
}
