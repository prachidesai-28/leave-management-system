package com.hrp.platform.ai.tools;

import java.util.List;
import java.util.Map;

/**
 * Result of a tool call.
 *
 * @param summary    deterministic one-paragraph statement of the result (used verbatim by the non-AI assistant)
 * @param modelData  compact, minimized data given to the language model (as untrusted data)
 * @param evidence   verified data shown to the user beside any generated text
 * @param links      allowlisted in-app links
 * @param proposalId set when the tool prepared an action proposal awaiting human confirmation
 * @param navigation set by the navigation tool
 */
public record ToolOutput(String summary, Map<String, Object> modelData, Evidence evidence, List<Link> links,
                         java.util.UUID proposalId, Link navigation) {

    public record Link(String label, String path) {}

    public record Source(String title, String version, String effectiveFrom, String anchor, String heading, String excerpt) {}

    public record Column(String key, String label) {}

    public record Evidence(String tool, String title, String summary, Map<String, Object> period, Map<String, Object> filters,
                           List<Column> columns, List<Map<String, Object>> rows, Map<String, Object> facts, List<Source> sources) {}

    public static ToolOutput of(String summary, Map<String, Object> modelData, Evidence evidence, List<Link> links) {
        return new ToolOutput(summary, modelData, evidence, links, null, null);
    }
}
