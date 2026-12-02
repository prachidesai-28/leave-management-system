package com.hrp.platform.ai;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Deterministic (non-AI) intent matching. Modules contribute rules that map common questions to tool
 * calls, so the assistant keeps working - with exact, data-backed answers - when no model is available.
 */
public interface AiIntentProvider {

    record PlannedCall(String tool, Map<String, Object> input) {}

    record Plan(int score, List<PlannedCall> calls) {}

    /** Returns plans that match the message; higher score wins. */
    List<Plan> match(String normalizedMessage, LocalDate today);
}
