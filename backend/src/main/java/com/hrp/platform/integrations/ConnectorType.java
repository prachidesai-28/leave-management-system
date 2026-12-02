package com.hrp.platform.integrations;

import java.util.List;
import java.util.Map;

/**
 * A trusted connector implementation shipped with the application. Administrators configure
 * instances of a connector type; they cannot upload new connector code.
 */
public interface ConnectorType {

    String type();

    String displayName();

    String description();

    /** Whether the connector calls out to {@code baseUrl} (and therefore needs SSRF validation). */
    boolean outbound();

    /** Whether inbound signed webhooks are accepted for this connector. */
    boolean inbound();

    /** Validates connector-specific settings; returns problems (empty = valid). */
    default List<String> validateSettings(Map<String, Object> settings) {
        return List.of();
    }

    /** Performs a connection test. Must honour the timeout in {@code context}. */
    TestResult test(ConnectorContext context);

    record TestResult(boolean success, String message) {}
}
