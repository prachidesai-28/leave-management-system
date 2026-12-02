package com.hrp.platform.ai;

/** Individually switchable AI features. All default to enabled; a disabled feature uses its deterministic fallback. */
public enum AiFeature {
    COPILOT,
    POLICY_QA,
    APPROVAL_ASSISTANT,
    REPORTS,
    EXCEPTION_SUMMARY,
    ACTIONS,
    BRIEFINGS,
    NAVIGATION
}
