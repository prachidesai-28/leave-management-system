package com.hrp.platform.ai.provider;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Provider-independent model interface. HR business logic never depends on a vendor SDK; adapters
 * (e.g. {@link AnthropicProvider}) translate to and from it.
 */
public interface AiProvider {

    /** Identifier stored in ai_configuration.provider, e.g. "ANTHROPIC". */
    String id();

    /** Starts a stateful tool-use session. The session keeps the provider-native transcript. */
    Session start(SessionSpec spec);

    /** Model identifiers the key can use for chat, when the provider can list them; empty when unsupported. */
    default List<String> listModels(String apiKey, String baseUrl, Duration timeout) {
        return List.of();
    }

    record ToolSpec(String name, String description, Map<String, Object> inputSchema) {}

    /** @param baseUrl only used by OpenAI-compatible adapters; already validated against the host allowlist */
    record SessionSpec(String apiKey, String model, String baseUrl, String system, List<ToolSpec> tools, int maxOutputTokens, Duration timeout) {}

    record ToolCall(String id, String name, String inputJson) {}

    record ToolResult(String toolCallId, String content, boolean isError) {}

    enum Stop { END, TOOL_USE, MAX_TOKENS, REFUSAL, OTHER }

    record Turn(String text, List<ToolCall> toolCalls, Stop stop, long inputTokens, long outputTokens) {}

    interface Session {
        /** Sends user text (first turn or follow-up). */
        Turn sendUser(String text);

        /** Returns tool results for the previous turn's tool calls. */
        Turn sendToolResults(List<ToolResult> results);
    }
}
