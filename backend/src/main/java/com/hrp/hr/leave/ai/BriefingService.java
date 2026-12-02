package com.hrp.hr.leave.ai;

import com.hrp.hr.leave.domain.LeaveException;
import com.hrp.hr.leave.domain.LeaveStatus;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.hr.leave.service.*;
import com.hrp.platform.ai.AiFeature;
import com.hrp.platform.ai.AiNarrator;
import com.hrp.platform.ai.tools.ToolContext;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.notifications.NotificationService;
import com.hrp.platform.security.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.IsoFields;
import java.util.*;

/**
 * Optional daily/weekly HR briefings. Contents are computed deterministically for the subscriber's
 * authorized scope; AI may rephrase them. Delivery is deduplicated per subscriber and period.
 */
@Service
public class BriefingService {

    private static final Logger log = LoggerFactory.getLogger(BriefingService.class);

    private final JdbcTemplate jdbc;
    private final LeaveRequestService requests;
    private final LeaveAccess access;
    private final AbsenceIndex absences;
    private final StaffingConflictService staffing;
    private final LeaveExceptionService exceptions;
    private final CalendarService calendars;
    private final AiNarrator narrator;
    private final NotificationService notifications;
    private final AppUserRepository users;
    private final RolePermissionService permissions;
    private final TransactionTemplate tx;
    private final boolean jobsEnabled;
    private final com.hrp.hr.employees.api.EmployeeDirectory directory;

    public BriefingService(com.hrp.hr.employees.api.EmployeeDirectory directory, JdbcTemplate jdbc, LeaveRequestService requests, LeaveAccess access, AbsenceIndex absences,
                           StaffingConflictService staffing, LeaveExceptionService exceptions, CalendarService calendars, AiNarrator narrator,
                           NotificationService notifications, AppUserRepository users, RolePermissionService permissions,
                           PlatformTransactionManager txManager, @Value("${hrp.jobs.enabled:true}") boolean jobsEnabled) {
        this.directory = directory;
        this.jdbc = jdbc;
        this.requests = requests;
        this.access = access;
        this.absences = absences;
        this.staffing = staffing;
        this.exceptions = exceptions;
        this.calendars = calendars;
        this.narrator = narrator;
        this.notifications = notifications;
        this.users = users;
        this.permissions = permissions;
        this.tx = new TransactionTemplate(txManager);
        this.jobsEnabled = jobsEnabled;
    }

    public record Briefing(String period, String scope, String mode, String text, Map<String, Object> facts, List<String> priorities) {}

    public record Subscription(boolean enabled, String frequency, String scope, String lastPeriod) {}

    public Briefing build(CurrentUser user, String frequency, LeaveAccess.Scope scope, boolean preview) {
        if (scope == LeaveAccess.Scope.SELF) throw ApiException.badRequest("INVALID_SCOPE", "Briefings cover a team or the organization");
        if (scope == LeaveAccess.Scope.ORG && !user.has(Permissions.LEAVE_ORG_READ)) throw ApiException.forbidden("Organization briefings require HR access");
        if (scope == LeaveAccess.Scope.TEAM && !user.hasAny(Permissions.LEAVE_TEAM_READ, Permissions.LEAVE_ORG_READ)) throw ApiException.forbidden("Briefings are for HR and Super Admins");
        LocalDate today = calendars.today(user.organizationId());
        int horizon = "WEEKLY".equals(frequency) ? 13 : 6;
        Optional<Set<UUID>> ids = access.employeesForScope(user, scope);
        int pending = requests.pendingForApprover(user).size();
        AbsenceIndex.Snapshot upcoming = absences.load(user.organizationId(), ids, List.of(LeaveStatus.APPROVED), today, today.plusDays(horizon), null, null);
        int conflicts = staffing.analyze(user, scope, today, today.plusDays(horizon), true, null).conflicts().size();
        int openExceptions = user.has(Permissions.LEAVE_EXCEPTION_MANAGE)
                ? exceptions.list(user, List.of(LeaveException.Status.OPEN), null).size() : -1;
        Long newSince = jdbc.queryForObject("""
                select count(*) from leave_request where organization_id = ? and submitted_at >= now() - make_interval(days => ?)""",
                Long.class, user.organizationId(), "WEEKLY".equals(frequency) ? 7 : 1);

        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("Awaiting your decision", pending);
        facts.put("Approved absences in next " + (horizon + 1) + " days", upcoming.requests().size());
        facts.put("Staffing-threshold breaches ahead", conflicts);
        if (openExceptions >= 0) facts.put("Open exceptions", openExceptions);
        if (scope == LeaveAccess.Scope.ORG) facts.put("New requests since last " + ("WEEKLY".equals(frequency) ? "week" : "day"), newSince);
        List<String> priorities = new ArrayList<>();
        if (pending > 0) priorities.add("Decide " + pending + " pending request(s), oldest first.");
        if (conflicts > 0) priorities.add("Check coverage on " + conflicts + " day(s) that exceed staffing thresholds.");
        if (openExceptions > 0) priorities.add("Work through " + openExceptions + " open exception(s), high severity first.");
        if (priorities.isEmpty()) priorities.add("Nothing needs attention right now.");
        String deterministic = String.join(" ", facts.entrySet().stream().map(e -> e.getKey() + ": " + e.getValue() + ".").toList());

        ToolContext ctx = new ToolContext(user, today);
        AiNarrator.Narration n = narrator.narrate(user, AiFeature.BRIEFINGS,
                "Write a short " + frequency.toLowerCase() + " HR briefing from these figures and priorities.", Map.of("facts", facts, "priorities", priorities), ctx);
        return new Briefing(periodKey(frequency, today), scope.name(), n.available() ? "AI" : "DETERMINISTIC",
                n.available() ? n.text() : deterministic, facts, priorities);
    }

    public Subscription subscription(CurrentUser user) {
        List<Subscription> s = jdbc.query("select enabled, frequency, scope, last_period_key from ai_briefing_subscription where user_id = ?",
                (rs, i) -> new Subscription(rs.getBoolean(1), rs.getString(2), rs.getString(3), rs.getString(4)), user.userId());
        return s.isEmpty() ? new Subscription(false, "DAILY", user.has(Permissions.LEAVE_ORG_READ) ? "ORG" : "TEAM", null) : s.get(0);
    }

    public Subscription subscribe(CurrentUser user, boolean enabled, String frequency, String scope) {
        if (!user.hasAny(Permissions.LEAVE_TEAM_READ, Permissions.LEAVE_ORG_READ)) throw ApiException.forbidden("Briefings are for HR and Super Admins");
        if ("ORG".equals(scope) && !user.has(Permissions.LEAVE_ORG_READ)) throw ApiException.forbidden("Organization briefings require HR access");
        tx.executeWithoutResult(s -> jdbc.update("""
                insert into ai_briefing_subscription (id, organization_id, user_id, frequency, scope, enabled) values (?,?,?,?,?,?)
                on conflict (user_id) do update set frequency = excluded.frequency, scope = excluded.scope, enabled = excluded.enabled""",
                UUID.randomUUID(), user.organizationId(), user.userId(), frequency, scope, enabled));
        return subscription(user);
    }

    /** Sends due briefings once per period (dedupe key per user and period). Weekly briefings go out on Mondays. */
    @Scheduled(cron = "0 0 7 * * *")
    public void sendDue() {
        if (!jobsEnabled) return;
        List<Map<String, Object>> subs = jdbc.queryForList("select user_id, organization_id, frequency, scope from ai_briefing_subscription where enabled");
        for (Map<String, Object> s : subs) {
            try {
                UUID userId = (UUID) s.get("user_id");
                AppUser u = users.findById(userId).filter(AppUser::isActive).orElse(null);
                if (u == null) continue;
                CurrentUser cu = new CurrentUser(u.getId(), u.getOrganizationId(), null, u.getEmail(), u.getDisplayName(), u.getRoles(),
                        permissions.permissionsFor(u.getRoles()));
                String frequency = (String) s.get("frequency");
                LocalDate today = calendars.today(u.getOrganizationId());
                if ("WEEKLY".equals(frequency) && today.getDayOfWeek() != DayOfWeek.MONDAY) continue;
                Briefing b = build(withEmployee(cu), frequency, LeaveAccess.Scope.valueOf((String) s.get("scope")), false);
                tx.executeWithoutResult(t -> {
                    boolean sent = notifications.notify(u.getOrganizationId(), userId, "ai.briefing",
                            Map.of("period", frequency.toLowerCase(), "summary", b.text() + "\n\n" + String.join("\n", b.priorities())),
                            "/", "briefing:" + userId + ":" + b.period());
                    if (sent) jdbc.update("update ai_briefing_subscription set last_period_key = ? where user_id = ?", b.period(), userId);
                });
            } catch (RuntimeException e) {
                log.warn("Briefing failed for subscriber {}: {}", s.get("user_id"), e.getMessage());
            }
        }
    }

    private CurrentUser withEmployee(CurrentUser cu) {
        UUID emp = directory.findByUser(cu.organizationId(), cu.userId()).map(com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef::id).orElse(null);
        return new CurrentUser(cu.userId(), cu.organizationId(), emp, cu.email(), cu.displayName(), cu.roles(), cu.permissions());
    }

    static String periodKey(String frequency, LocalDate d) {
        return "WEEKLY".equals(frequency) ? d.getYear() + "-W" + d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) : d.toString();
    }
}
