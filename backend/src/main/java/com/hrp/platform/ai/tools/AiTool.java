package com.hrp.platform.ai.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.hrp.platform.ai.AiFeature;

import java.util.List;
import java.util.Map;

/**
 * An explicitly registered, allowlisted capability the assistant may invoke. Implementations must:
 * validate input strictly, enforce authorization for {@code ctx.user()}, return the minimum data needed,
 * and never perform consequential changes (those are returned as action proposals for human confirmation).
 */
public interface AiTool {

    String name();

    String description();

    /** JSON Schema (object) for the input. */
    Map<String, Object> inputSchema();

    /** Owning module; the tool is unavailable while that module is inactive. */
    String moduleId();

    AiFeature feature();

    /** The tool is offered only to users holding at least one of these permissions. */
    List<String> anyPermission();

    ToolOutput execute(ToolContext ctx, JsonNode input);
}
