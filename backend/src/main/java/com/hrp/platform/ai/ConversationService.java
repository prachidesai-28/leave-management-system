package com.hrp.platform.ai;

import com.hrp.platform.common.ApiException;
import com.hrp.platform.common.Json;
import com.hrp.platform.security.CurrentUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/** Owner-only conversation history with per-organization retention. */
@Service
public class ConversationService {

    private final JdbcTemplate jdbc;
    private final Json json;
    private final Clock clock;

    public ConversationService(JdbcTemplate jdbc, Json json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    public record Message(String role, String content, Instant at, Map<String, Object> response) {}

    public record ConversationSummary(UUID id, String title, Instant updatedAt) {}

    @Transactional
    public UUID getOrCreate(CurrentUser user, UUID id, String firstMessage) {
        if (id != null) {
            Integer n = jdbc.queryForObject("select count(*) from ai_conversation where id = ? and user_id = ? and organization_id = ?",
                    Integer.class, id, user.userId(), user.organizationId());
            if (n == null || n == 0) throw ApiException.notFound("Conversation");
            return id;
        }
        UUID newId = UUID.randomUUID();
        String title = firstMessage.length() > 80 ? firstMessage.substring(0, 80) + "…" : firstMessage;
        jdbc.update("insert into ai_conversation (id, organization_id, user_id, title, created_at, updated_at) values (?,?,?,?,?,?)",
                newId, user.organizationId(), user.userId(), title, Timestamp.from(clock.instant()), Timestamp.from(clock.instant()));
        return newId;
    }

    /** Recent turns for context (text only). */
    public List<Message> recent(UUID conversationId, int limit) {
        List<Message> list = jdbc.query("select role, content, created_at from ai_message where conversation_id = ? order by created_at desc limit ?",
                (rs, i) -> new Message(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant(), null), conversationId, limit);
        Collections.reverse(list);
        return list;
    }

    @Transactional
    public void append(UUID conversationId, String role, String content, Object response) {
        Instant now = clock.instant();
        jdbc.update("insert into ai_message (id, conversation_id, role, content, response_json, created_at) values (?,?,?,?,cast(? as jsonb),?)",
                UUID.randomUUID(), conversationId, role, content, response == null ? null : json.write(response), Timestamp.from(now));
        jdbc.update("update ai_conversation set updated_at = ? where id = ?", Timestamp.from(now), conversationId);
    }

    public List<ConversationSummary> list(CurrentUser user) {
        return jdbc.query("select id, title, updated_at from ai_conversation where user_id = ? and organization_id = ? order by updated_at desc limit 30",
                (rs, i) -> new ConversationSummary(rs.getObject(1, UUID.class), rs.getString(2), rs.getTimestamp(3).toInstant()),
                user.userId(), user.organizationId());
    }

    public List<Message> messages(CurrentUser user, UUID id) {
        getOrCreate(user, id, "");
        return jdbc.query("select role, content, created_at, response_json from ai_message where conversation_id = ? order by created_at",
                (rs, i) -> new Message(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant(),
                        rs.getString(4) == null ? null : json.toMap(json.tree(rs.getString(4)))), id);
    }

    @Transactional
    public void delete(CurrentUser user, UUID id) {
        int n = jdbc.update("delete from ai_conversation where id = ? and user_id = ? and organization_id = ?", id, user.userId(), user.organizationId());
        if (n == 0) throw ApiException.notFound("Conversation");
    }

    /** Deletes conversations older than each organization's retention setting (0 days = keep nothing past a day). */
    @Scheduled(cron = "0 30 2 * * *")
    @Transactional
    public int purgeExpired() {
        return jdbc.update("""
                delete from ai_conversation c using ai_configuration a
                where a.organization_id = c.organization_id
                  and c.updated_at < now() - make_interval(days => greatest(a.conversation_retention_days, 1))""");
    }
}
