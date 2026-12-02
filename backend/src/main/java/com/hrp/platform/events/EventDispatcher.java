package com.hrp.platform.events;

import com.fasterxml.jackson.core.type.TypeReference;
import com.hrp.platform.common.Json;
import com.hrp.platform.modules.ModuleStateService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Fans outbox events out to subscribed consumers and delivers them with retries, exponential backoff
 * and dead-lettering. Each delivery runs in its own transaction together with the consumer's writes.
 */
@Service
public class EventDispatcher {

    private static final Logger log = LoggerFactory.getLogger(EventDispatcher.class);
    public static final int MAX_ATTEMPTS = 5;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Map<String, EventConsumer> consumers;
    private final ModuleStateService modules;
    private final Json json;
    private final Clock clock;
    private final boolean jobsEnabled;

    public EventDispatcher(JdbcTemplate jdbc, PlatformTransactionManager txManager, List<EventConsumer> consumers,
                           ModuleStateService modules, Json json, Clock clock,
                           @org.springframework.beans.factory.annotation.Value("${hrp.jobs.enabled:true}") boolean jobsEnabled) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.consumers = consumers.stream().collect(Collectors.toMap(EventConsumer::consumerId, Function.identity()));
        this.modules = modules;
        this.json = json;
        this.clock = clock;
        this.jobsEnabled = jobsEnabled;
    }

    @Scheduled(fixedDelayString = "${hrp.jobs.event-dispatch-interval:PT5S}", initialDelay = 10_000)
    public void scheduled() {
        if (jobsEnabled) dispatchNow();
    }

    /** Runs one fan-out + delivery cycle. Returns the number of deliveries attempted. */
    public synchronized int dispatchNow() {
        fanOut();
        List<UUID> due = jdbc.queryForList("""
                select id from event_delivery where status in ('PENDING','FAILED') and next_attempt_at <= ?
                order by next_attempt_at limit 100""", UUID.class, Timestamp.from(clock.instant()));
        int attempted = 0;
        for (UUID deliveryId : due) {
            if (deliver(deliveryId)) attempted++;
        }
        return attempted;
    }

    private void fanOut() {
        tx.executeWithoutResult(status -> {
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    select id, event_type from event_outbox where fanned_out_at is null
                    order by occurred_at limit 200 for update skip locked""");
            Instant now = clock.instant();
            for (Map<String, Object> row : rows) {
                UUID eventId = (UUID) row.get("id");
                String type = (String) row.get("event_type");
                for (EventConsumer c : consumers.values()) {
                    if (c.eventTypes().contains(type)) {
                        jdbc.update("""
                                insert into event_delivery (id, event_id, consumer_id, status, attempts, next_attempt_at)
                                values (?, ?, ?, 'PENDING', 0, ?) on conflict (event_id, consumer_id) do nothing""",
                                UUID.randomUUID(), eventId, c.consumerId(), Timestamp.from(now));
                    }
                }
                jdbc.update("update event_outbox set fanned_out_at = ? where id = ?", Timestamp.from(now), eventId);
            }
        });
    }

    private boolean deliver(UUID deliveryId) {
        String[] failure = new String[1];
        int[] attemptsHolder = new int[1];
        Boolean handled;
        try {
            handled = tx.execute(status -> {
                List<Map<String, Object>> rows = jdbc.queryForList("""
                        select d.consumer_id, d.attempts, e.* from event_delivery d join event_outbox e on e.id = d.event_id
                        where d.id = ? and d.status in ('PENDING','FAILED') for update of d skip locked""", deliveryId);
                if (rows.isEmpty()) return false;
                Map<String, Object> row = rows.get(0);
                attemptsHolder[0] = ((Number) row.get("attempts")).intValue();
                EventConsumer consumer = consumers.get((String) row.get("consumer_id"));
                if (consumer == null) {
                    jdbc.update("update event_delivery set status = 'SKIPPED', last_error = 'Consumer no longer installed' where id = ?", deliveryId);
                    return true;
                }
                if (!modules.isActive(consumer.moduleId())) {
                    // Held (not dropped) while the owning module is inactive; resumes on reactivation.
                    jdbc.update("update event_delivery set next_attempt_at = ? where id = ?",
                            Timestamp.from(clock.instant().plus(Duration.ofMinutes(1))), deliveryId);
                    return false;
                }
                consumer.handle(toEnvelope(row));
                jdbc.update("update event_delivery set status = 'DELIVERED', attempts = attempts + 1, delivered_at = ?, last_error = null where id = ?",
                        Timestamp.from(clock.instant()), deliveryId);
                return true;
            });
        } catch (RuntimeException e) {
            failure[0] = e.getClass().getSimpleName() + ": " + Objects.toString(e.getMessage(), "");
            handled = true;
        }
        if (failure[0] != null) recordFailure(deliveryId, attemptsHolder[0] + 1, failure[0]);
        return Boolean.TRUE.equals(handled);
    }

    private void recordFailure(UUID deliveryId, int attempts, String error) {
        String status = attempts >= MAX_ATTEMPTS ? "DEAD" : "FAILED";
        long backoffSeconds = (long) Math.min(3600, 10 * Math.pow(2, attempts - 1));
        String trimmed = error.length() > 500 ? error.substring(0, 500) : error;
        tx.executeWithoutResult(s -> jdbc.update("""
                update event_delivery set status = ?, attempts = ?, last_error = ?, next_attempt_at = ? where id = ?""",
                status, attempts, trimmed, Timestamp.from(clock.instant().plusSeconds(backoffSeconds)), deliveryId));
        if ("DEAD".equals(status)) log.error("Event delivery {} dead-lettered after {} attempts: {}", deliveryId, attempts, trimmed);
        else log.warn("Event delivery {} failed (attempt {}): {}", deliveryId, attempts, trimmed);
    }

    /** Re-queues a dead-lettered or failed delivery for immediate retry. */
    public boolean retry(UUID deliveryId) {
        Integer updated = tx.execute(s -> jdbc.update("""
                update event_delivery set status = 'PENDING', attempts = 0, next_attempt_at = ? where id = ? and status in ('DEAD','FAILED')""",
                Timestamp.from(clock.instant()), deliveryId));
        return updated != null && updated > 0;
    }

    private EventEnvelope toEnvelope(Map<String, Object> row) {
        Object payload = row.get("payload");
        Map<String, Object> map = json.mapper().convertValue(json.tree(payload.toString()), new TypeReference<>() {});
        return new EventEnvelope((UUID) row.get("id"), (String) row.get("event_type"), ((Number) row.get("event_version")).intValue(),
                (String) row.get("source_module"), (UUID) row.get("organization_id"), (String) row.get("aggregate_type"),
                (String) row.get("aggregate_id"), ((Timestamp) row.get("occurred_at")).toInstant(),
                (String) row.get("correlation_id"), map);
    }

    public Collection<EventConsumer> consumers() {
        return consumers.values();
    }
}
