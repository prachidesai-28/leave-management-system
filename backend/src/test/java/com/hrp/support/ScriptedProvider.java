package com.hrp.support;

import com.hrp.platform.ai.provider.AiProvider;

import java.util.*;
import java.util.function.Function;

/**
 * Test double for an LLM provider. Each test scripts the model's turns; the double records exactly what
 * the platform sent (system prompt, offered tools, user text and tool results) so tests can assert on it.
 */
public class ScriptedProvider implements AiProvider {

    public record Exchange(SessionSpec spec, List<String> userMessages, List<ToolResult> toolResults) {}

    private final Deque<Function<Exchange, Turn>> script = new ArrayDeque<>();
    public final List<Exchange> sessions = Collections.synchronizedList(new ArrayList<>());

    @Override
    public String id() {
        return "GROQ";
    }

    public synchronized void reset() {
        script.clear();
        sessions.clear();
    }

    public synchronized void then(Function<Exchange, Turn> step) {
        script.addLast(step);
    }

    public static Turn text(String text) {
        return new Turn(text, List.of(), Stop.END, 10, 5);
    }

    public static Turn toolCall(String name, String json) {
        return new Turn("", List.of(new ToolCall("call-" + UUID.randomUUID(), name, json)), Stop.TOOL_USE, 10, 5);
    }

    @Override
    public Session start(SessionSpec spec) {
        Exchange ex = new Exchange(spec, new ArrayList<>(), new ArrayList<>());
        sessions.add(ex);
        return new Session() {
            public Turn sendUser(String text) {
                ex.userMessages().add(text);
                return next(ex);
            }

            public Turn sendToolResults(List<ToolResult> results) {
                ex.toolResults().addAll(results);
                return next(ex);
            }
        };
    }

    private synchronized Turn next(Exchange ex) {
        Function<Exchange, Turn> step = script.pollFirst();
        return step == null ? text("(no scripted reply)") : step.apply(ex);
    }
}
