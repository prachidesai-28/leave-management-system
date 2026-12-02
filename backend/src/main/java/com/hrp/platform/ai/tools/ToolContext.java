package com.hrp.platform.ai.tools;

import com.hrp.platform.security.CurrentUser;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Per-request context for tool execution. {@link #sensitive(String)} registers personal values
 * (names, emails, employee codes) so they can be pseudonymized before data is sent to an external
 * model provider and restored in the final answer shown to the authorized user.
 */
public final class ToolContext {

    private final CurrentUser user;
    private final LocalDate today;
    private final Map<String, String> sensitive = new LinkedHashMap<>();

    public ToolContext(CurrentUser user, LocalDate today) {
        this.user = user;
        this.today = today;
    }

    public CurrentUser user() { return user; }

    public LocalDate today() { return today; }

    /** Registers a personal value and returns it unchanged (for fluent use when building data). */
    public String sensitive(String value) {
        if (value != null && value.length() >= 2) sensitive.computeIfAbsent(value, v -> "[Person " + (sensitive.size() + 1) + "]");
        return value;
    }

    public Map<String, String> sensitiveValues() {
        return sensitive;
    }
}
