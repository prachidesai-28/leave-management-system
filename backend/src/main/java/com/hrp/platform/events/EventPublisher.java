package com.hrp.platform.events;

import com.hrp.platform.common.CorrelationIdFilter;
import com.hrp.platform.common.Json;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Writes events to the transactional outbox in the caller's transaction. */
@Service
public class EventPublisher {

    private final JdbcTemplate jdbc;
    private final Json json;
    private final Clock clock;

    public EventPublisher(JdbcTemplate jdbc, Json json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID publish(String type, int version, String sourceModule, UUID organizationId,
                        String aggregateType, Object aggregateId, Map<String, Object> payload) {
        UUID id = UUID.randomUUID();
        Instant now = clock.instant();
        jdbc.update("""
                insert into event_outbox (id, organization_id, event_type, event_version, source_module, aggregate_type,
                    aggregate_id, payload, correlation_id, occurred_at)
                values (?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), ?, ?)""",
                id, organizationId, type, version, sourceModule, aggregateType, aggregateId.toString(),
                json.write(payload), CorrelationIdFilter.current(), Timestamp.from(now));
        return id;
    }
}
