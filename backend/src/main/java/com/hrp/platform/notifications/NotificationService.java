package com.hrp.platform.notifications;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);
    public static final int MAX_ATTEMPTS = 5;

    private final JdbcTemplate jdbc;
    private final Map<String, NotificationTemplate> templates;
    private final Map<String, NotificationChannel> channels;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final boolean jobsEnabled;

    public NotificationService(JdbcTemplate jdbc, List<NotificationTemplateProvider> providers, List<NotificationChannel> channels,
                               PlatformTransactionManager txManager, Clock clock, @Value("${hrp.jobs.enabled:true}") boolean jobsEnabled) {
        this.jdbc = jdbc;
        this.templates = providers.stream().flatMap(p -> p.templates().stream())
                .collect(Collectors.toMap(NotificationTemplate::key, Function.identity()));
        this.channels = channels.stream().collect(Collectors.toMap(NotificationChannel::name, Function.identity()));
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
        this.jobsEnabled = jobsEnabled;
    }

    public Collection<NotificationTemplate> templates() {
        return templates.values();
    }

    /**
     * Stores an in-app notification in the caller's transaction and queues channel deliveries.
     * Returns false when {@code dedupeKey} was already used (duplicate suppressed).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean notify(UUID orgId, UUID recipientUserId, String templateKey, Map<String, ?> params, String link, String dedupeKey) {
        NotificationTemplate t = templates.get(templateKey);
        if (t == null) throw new IllegalArgumentException("Unknown notification template " + templateKey);
        return store(orgId, recipientUserId, templateKey, t.renderTitle(params), t.renderBody(params), link, dedupeKey);
    }

    /** Free-text notification (e.g. an HR announcement confirmed through an AI action proposal). */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean notifyText(UUID orgId, UUID recipientUserId, String title, String body, String link, String dedupeKey) {
        return store(orgId, recipientUserId, "platform.custom", title, body, link, dedupeKey);
    }

    private boolean store(UUID orgId, UUID recipient, String templateKey, String title, String body, String link, String dedupeKey) {
        UUID id = UUID.randomUUID();
        Instant now = clock.instant();
        int inserted = jdbc.update("""
                insert into notification (id, organization_id, recipient_user_id, template_key, title, body, link, dedupe_key, created_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict (dedupe_key) do nothing""",
                id, orgId, recipient, templateKey, truncate(title, 300), body, link, dedupeKey, Timestamp.from(now));
        if (inserted == 0) return false;
        for (NotificationChannel c : channels.values()) {
            if (!c.enabled()) continue;
            jdbc.update("""
                    insert into notification_delivery (id, notification_id, channel, status, attempts, next_attempt_at)
                    values (?, ?, ?, 'PENDING', 0, ?)""", UUID.randomUUID(), id, c.name(), Timestamp.from(now));
        }
        return true;
    }

    @Scheduled(fixedDelay = 10_000, initialDelay = 15_000)
    public void scheduledDelivery() {
        if (jobsEnabled) deliverPending();
    }

    /** Attempts due channel deliveries. Failures are recorded and retried; they never affect the notification itself. */
    public int deliverPending() {
        List<Map<String, Object>> due = jdbc.queryForList("""
                select d.id, d.channel, d.attempts, n.title, n.body, n.link, u.email
                from notification_delivery d join notification n on n.id = d.notification_id
                join app_user u on u.id = n.recipient_user_id
                where d.status in ('PENDING','FAILED') and d.next_attempt_at <= ? order by d.next_attempt_at limit 100""",
                Timestamp.from(clock.instant()));
        int delivered = 0;
        for (Map<String, Object> row : due) {
            UUID id = (UUID) row.get("id");
            NotificationChannel channel = channels.get((String) row.get("channel"));
            int attempts = ((Number) row.get("attempts")).intValue() + 1;
            try {
                if (channel == null) throw new IllegalStateException("Channel not installed");
                channel.deliver(new NotificationChannel.Message((String) row.get("email"), (String) row.get("title"),
                        (String) row.get("body"), (String) row.get("link")));
                tx.executeWithoutResult(s -> jdbc.update("update notification_delivery set status='DELIVERED', attempts=?, delivered_at=?, last_error=null where id=?",
                        attempts, Timestamp.from(clock.instant()), id));
                delivered++;
            } catch (Exception e) {
                String status = attempts >= MAX_ATTEMPTS ? "DEAD" : "FAILED";
                long backoff = (long) Math.min(3600, 30 * Math.pow(2, attempts - 1));
                String error = truncate(e.getClass().getSimpleName() + ": " + Objects.toString(e.getMessage(), ""), 500);
                tx.executeWithoutResult(s -> jdbc.update("update notification_delivery set status=?, attempts=?, last_error=?, next_attempt_at=? where id=?",
                        status, attempts, error, Timestamp.from(clock.instant().plusSeconds(backoff)), id));
                log.warn("Notification delivery {} via {} failed (attempt {}): {}", id, row.get("channel"), attempts, error);
            }
        }
        return delivered;
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
