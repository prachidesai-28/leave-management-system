package com.hrp.platform.ai.actions;

import com.hrp.platform.security.CurrentUser;

import java.util.Map;

/**
 * Executes one type of AI-prepared action through the normal application service. {@link #prepare}
 * runs when the proposal is created and again at confirmation time, so stale or no-longer-permitted
 * proposals fail validation instead of executing.
 */
public interface AiActionHandler {

    String actionType();

    /** Permission the confirming user must hold (in addition to ai.action.confirm). */
    String requiredPermission();

    record Prepared(String title, Map<String, Object> preview, int affectedCount) {}

    /** Validates the payload for {@code user} and describes the change. Throws ApiException when invalid. */
    Prepared prepare(CurrentUser user, Map<String, Object> payload);

    /** Performs the change in the caller's transaction and returns a result summary. */
    Map<String, Object> execute(CurrentUser user, Map<String, Object> payload);
}
