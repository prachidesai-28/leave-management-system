package com.hrp.platform.events;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Versioned domain event contract shared by all modules. Payloads carry identifiers and
 * non-sensitive facts only (never medical reasons, documents or free-text comments).
 */
public record EventEnvelope(
        UUID eventId,
        String type,
        int version,
        String sourceModule,
        UUID organizationId,
        String aggregateType,
        String aggregateId,
        Instant occurredAt,
        String correlationId,
        Map<String, Object> payload) {
}
