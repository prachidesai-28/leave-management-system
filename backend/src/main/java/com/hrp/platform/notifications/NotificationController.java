package com.hrp.platform.notifications;

import com.hrp.platform.common.PageResponse;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {

    private final JdbcTemplate jdbc;
    private final CurrentUserProvider users;

    public NotificationController(JdbcTemplate jdbc, CurrentUserProvider users) {
        this.jdbc = jdbc;
        this.users = users;
    }

    public record NotificationView(UUID id, String templateKey, String title, String body, String link, Instant readAt, Instant createdAt) {}

    @GetMapping
    public PageResponse<NotificationView> list(@RequestParam(defaultValue = "false") boolean unreadOnly,
                                               @RequestParam(defaultValue = "0") int page,
                                               @RequestParam(required = false) Integer size) {
        CurrentUser user = users.require(Permissions.NOTIFICATION_SELF);
        int s = PageResponse.clampSize(size);
        int p = Math.max(0, page);
        String where = "recipient_user_id = ? and organization_id = ?" + (unreadOnly ? " and read_at is null" : "");
        Long total = jdbc.queryForObject("select count(*) from notification where " + where, Long.class, user.userId(), user.organizationId());
        List<NotificationView> items = jdbc.query("select id, template_key, title, body, link, read_at, created_at from notification where "
                        + where + " order by created_at desc limit ? offset ?",
                (rs, i) -> new NotificationView(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getTimestamp(6) == null ? null : rs.getTimestamp(6).toInstant(), rs.getTimestamp(7).toInstant()),
                user.userId(), user.organizationId(), s, p * s);
        long t = total == null ? 0 : total;
        return new PageResponse<>(items, p, s, t, (int) Math.ceil(t / (double) s));
    }

    @GetMapping("/unread-count")
    public Map<String, Long> unreadCount() {
        CurrentUser user = users.require(Permissions.NOTIFICATION_SELF);
        Long count = jdbc.queryForObject("select count(*) from notification where recipient_user_id = ? and read_at is null",
                Long.class, user.userId());
        return Map.of("count", count == null ? 0 : count);
    }

    @PostMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void markRead(@PathVariable UUID id) {
        CurrentUser user = users.require(Permissions.NOTIFICATION_SELF);
        // Scoped to the recipient: other users' notifications are silently unaffected.
        jdbc.update("update notification set read_at = ? where id = ? and recipient_user_id = ? and read_at is null",
                Timestamp.from(Instant.now()), id, user.userId());
    }

    @PostMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void markAllRead() {
        CurrentUser user = users.require(Permissions.NOTIFICATION_SELF);
        jdbc.update("update notification set read_at = ? where recipient_user_id = ? and read_at is null",
                Timestamp.from(Instant.now()), user.userId());
    }
}
