package com.hrp.platform.ai;

import com.hrp.platform.common.ApiException;
import com.hrp.platform.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Usage metering, per-user rate limits and daily token budgets. Records metadata only - never prompts or answers. */
@Service
public class AiUsageService {

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Map<UUID, Deque<Long>> windows = new ConcurrentHashMap<>();

    public AiUsageService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public void checkRateLimit(CurrentUser user, AiConfiguration c) {
        long now = clock.millis();
        Deque<Long> w = windows.computeIfAbsent(user.userId(), k -> new ArrayDeque<>());
        synchronized (w) {
            while (!w.isEmpty() && now - w.peekFirst() > 60_000) w.pollFirst();
            if (w.size() >= c.getRequestsPerMinutePerUser()) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_RATE_LIMITED", "You've reached the assistant's request limit. Try again in a minute.");
            }
            w.addLast(now);
        }
    }

    public boolean withinDailyBudget(UUID orgId, AiConfiguration c) {
        Long used = jdbc.queryForObject("select coalesce(sum(input_tokens + output_tokens), 0) from ai_usage_record where organization_id = ? and created_at >= ?",
                Long.class, orgId, Timestamp.from(clock.instant().truncatedTo(ChronoUnit.DAYS)));
        return used == null || used < c.getDailyTokenBudget();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(CurrentUser user, AiFeature feature, String provider, String model, long inTokens, long outTokens,
                       long latencyMs, String status, Collection<String> tools, String errorCode) {
        String toolList = tools == null ? null : String.join(",", new TreeSet<>(tools));
        if (toolList != null && toolList.length() > 500) toolList = toolList.substring(0, 500);
        jdbc.update("""
                insert into ai_usage_record (id, organization_id, user_id, feature, provider, model, input_tokens, output_tokens,
                    latency_ms, status, tools_used, error_code, created_at) values (?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                UUID.randomUUID(), user.organizationId(), user.userId(), feature.name(), provider, model, (int) inTokens, (int) outTokens,
                (int) Math.min(latencyMs, Integer.MAX_VALUE), status, toolList, errorCode, Timestamp.from(clock.instant()));
    }

    public record UsageStats(int days, long requests, long inputTokens, long outputTokens, long tokensToday, int dailyTokenBudget,
                             Double avgLatencyMs, Double p95LatencyMs, Map<String, Long> byStatus, Map<String, Long> byFeature,
                             List<Map<String, Object>> daily, List<Map<String, Object>> recentErrors) {}

    public UsageStats stats(UUID orgId, AiConfiguration c, int days) {
        Timestamp since = Timestamp.from(Instant.now(clock).minus(days, ChronoUnit.DAYS));
        Map<String, Object> agg = jdbc.queryForMap("""
                select count(*) as requests, coalesce(sum(input_tokens),0) as input, coalesce(sum(output_tokens),0) as output,
                       avg(latency_ms) as avg_latency, percentile_cont(0.95) within group (order by latency_ms) as p95
                from ai_usage_record where organization_id = ? and created_at >= ?""", orgId, since);
        Map<String, Long> byStatus = new TreeMap<>();
        jdbc.query("select status, count(*) from ai_usage_record where organization_id = ? and created_at >= ? group by status",
                rs -> { byStatus.put(rs.getString(1), rs.getLong(2)); }, orgId, since);
        Map<String, Long> byFeature = new TreeMap<>();
        jdbc.query("select feature, count(*) from ai_usage_record where organization_id = ? and created_at >= ? group by feature",
                rs -> { byFeature.put(rs.getString(1), rs.getLong(2)); }, orgId, since);
        List<Map<String, Object>> daily = jdbc.queryForList("""
                select to_char(date_trunc('day', created_at), 'YYYY-MM-DD') as day, count(*) as requests,
                       sum(input_tokens + output_tokens) as tokens, sum(case when status not in ('OK') then 1 else 0 end) as non_ok
                from ai_usage_record where organization_id = ? and created_at >= ? group by 1 order by 1""", orgId, since);
        List<Map<String, Object>> errors = jdbc.queryForList("""
                select created_at, feature, provider, status, error_code from ai_usage_record
                where organization_id = ? and status not in ('OK') order by created_at desc limit 20""", orgId);
        Long today = jdbc.queryForObject("select coalesce(sum(input_tokens + output_tokens), 0) from ai_usage_record where organization_id = ? and created_at >= ?",
                Long.class, orgId, Timestamp.from(clock.instant().truncatedTo(ChronoUnit.DAYS)));
        return new UsageStats(days, ((Number) agg.get("requests")).longValue(), ((Number) agg.get("input")).longValue(),
                ((Number) agg.get("output")).longValue(), today == null ? 0 : today, c.getDailyTokenBudget(),
                agg.get("avg_latency") == null ? null : ((Number) agg.get("avg_latency")).doubleValue(),
                agg.get("p95") == null ? null : ((Number) agg.get("p95")).doubleValue(), byStatus, byFeature, daily, errors);
    }
}
