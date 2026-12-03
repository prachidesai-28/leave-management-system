package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.security.AppUser;
import com.hrp.platform.security.AppUserRepository;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Private iCal (RFC 5545) feed that Google Calendar, Outlook or Apple Calendar can subscribe to. It holds the
 * user's own leave (pending and approved), WFH / on-duty days, the holidays for their work location and, for
 * managers, their reporting line's approved leave (shown only as "on leave", never the leave type).
 * The secret link is the only credential, so it can be rotated or turned off at any time.
 */
@Service
public class CalendarFeedService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final CalendarFeedRepository feeds;
    private final AppUserRepository users;
    private final EmployeeDirectory directory;
    private final LeaveRequestRepository requests;
    private final LeaveTypeRepository types;
    private final HolidayRepository holidays;
    private final WorkRequestRepository work;
    private final CalendarService calendars;
    private final AuditService audit;
    private final Clock clock;

    public CalendarFeedService(CalendarFeedRepository feeds, AppUserRepository users, EmployeeDirectory directory,
                               LeaveRequestRepository requests, LeaveTypeRepository types, HolidayRepository holidays,
                               WorkRequestRepository work, CalendarService calendars, AuditService audit, Clock clock) {
        this.feeds = feeds;
        this.users = users;
        this.directory = directory;
        this.requests = requests;
        this.types = types;
        this.holidays = holidays;
        this.work = work;
        this.calendars = calendars;
        this.audit = audit;
        this.clock = clock;
    }

    public record FeedStatus(boolean enabled, Instant createdAt, Instant lastUsedAt) {}

    /** Returned once, when the link is created; the token is not stored. */
    public record NewFeed(String token, String path, Instant createdAt) {}

    @Transactional(readOnly = true)
    public FeedStatus status(CurrentUser user) {
        return feeds.findById(user.userId()).map(f -> new FeedStatus(true, f.getCreatedAt(), f.getLastUsedAt()))
                .orElse(new FeedStatus(false, null, null));
    }

    /** Creates the link, or replaces it (the old link stops working). */
    @Transactional
    public NewFeed rotate(CurrentUser user) {
        CurrentUserProvider.require(user, Permissions.LEAVE_SELF);
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        feeds.findById(user.userId()).ifPresent(f -> { feeds.delete(f); feeds.flush(); });
        CalendarFeed f = feeds.save(new CalendarFeed(user.userId(), user.organizationId(), hash(token), clock.instant()));
        audit.record(user, "leave.calendar_feed.created", "calendar_feed", user.userId(), Map.of());
        return new NewFeed(token, "/api/v1/leave/ical/feed/" + token + ".ics", f.getCreatedAt());
    }

    @Transactional
    public void revoke(CurrentUser user) {
        feeds.findById(user.userId()).ifPresent(f -> {
            feeds.delete(f);
            audit.record(user, "leave.calendar_feed.revoked", "calendar_feed", user.userId(), Map.of());
        });
    }

    /** Builds the feed for a token. Unknown or revoked tokens, and deactivated accounts, get "not found". */
    @Transactional
    public String feed(String token) {
        CalendarFeed f = feeds.findByTokenHash(hash(token)).orElseThrow(() -> ApiException.notFound("Calendar"));
        AppUser account = users.findById(f.getUserId()).filter(AppUser::isActive).orElseThrow(() -> ApiException.notFound("Calendar"));
        UUID org = f.getOrganizationId();
        Instant now = clock.instant();
        f.used(now);
        EmployeeRef me = directory.findByUser(org, account.getId()).orElse(null);
        LocalDate today = calendars.today(org);
        LocalDate from = today.minusDays(90);
        LocalDate to = today.plusDays(400);
        Map<UUID, LeaveType> typeMap = types.findByOrganizationIdOrderByCode(org).stream().collect(Collectors.toMap(LeaveType::getId, t -> t));

        StringBuilder out = new StringBuilder();
        line(out, "BEGIN:VCALENDAR");
        line(out, "VERSION:2.0");
        line(out, "PRODID:-//HRP//Leave Management//EN");
        line(out, "CALSCALE:GREGORIAN");
        line(out, "METHOD:PUBLISH");
        line(out, "X-WR-CALNAME:" + text("Leave - " + account.getDisplayName()));
        line(out, "X-PUBLISHED-TTL:PT1H");
        String stamp = STAMP.format(now);

        if (me != null) {
            for (LeaveRequest r : requests.findInRangeForEmployees(org, List.of(me.id()), List.of(LeaveStatus.PENDING, LeaveStatus.APPROVED), from, to)) {
                LeaveType t = typeMap.get(r.getLeaveTypeId());
                String name = t == null ? "Leave" : t.getName();
                String part = r.getHours() != null ? " (" + r.getHours().stripTrailingZeros().toPlainString() + " h)"
                        : r.getStartDate().equals(r.getEndDate()) && r.getStartPortion() != DayPortion.FULL ? " (half day)" : "";
                event(out, "leave-" + r.getId(), stamp, r.getStartDate(), r.getEndDate(),
                        name + part + (r.getStatus() == LeaveStatus.PENDING ? " - pending" : ""), r.getStatus() == LeaveStatus.PENDING ? "TENTATIVE" : "CONFIRMED");
            }
            for (WorkRequest w : work.findInRangeForEmployees(org, List.of(me.id()), List.of(WorkRequest.Status.APPROVED), from, to)) {
                String what = w.getKind() == WorkRequest.Kind.WFH ? "Work from home" : "On duty" + (w.getPlace() == null ? "" : ": " + w.getPlace());
                event(out, "work-" + w.getId(), stamp, w.getStartDate(), w.getEndDate(), what, "CONFIRMED");
            }
            List<EmployeeRef> team = directory.reportingLine(org, me.id());
            if (!team.isEmpty()) {
                Map<UUID, EmployeeRef> byId = team.stream().collect(Collectors.toMap(EmployeeRef::id, e -> e));
                for (LeaveRequest r : requests.findInRangeForEmployees(org, byId.keySet(), List.of(LeaveStatus.APPROVED), from, to)) {
                    EmployeeRef e = byId.get(r.getEmployeeId());
                    event(out, "team-" + r.getId(), stamp, r.getStartDate(), r.getEndDate(), e.fullName() + " - on leave", "CONFIRMED");
                }
            }
        }
        String location = me == null ? null : me.location();
        for (Holiday h : holidays.findByOrganizationIdAndDateBetweenOrderByDate(org, from, to)) {
            if (!CalendarService.appliesTo(h, location)) continue;
            event(out, "holiday-" + h.getId(), stamp, h.getDate(), h.getDate(), "Holiday: " + h.getName(), "CONFIRMED");
        }
        line(out, "END:VCALENDAR");
        return out.toString();
    }

    private static void event(StringBuilder out, String uid, String stamp, LocalDate start, LocalDate end, String summary, String status) {
        line(out, "BEGIN:VEVENT");
        line(out, "UID:" + uid + "@hrp-leave");
        line(out, "DTSTAMP:" + stamp);
        line(out, "DTSTART;VALUE=DATE:" + DAY.format(start));
        line(out, "DTEND;VALUE=DATE:" + DAY.format(end.plusDays(1)));
        line(out, "SUMMARY:" + text(summary));
        line(out, "STATUS:" + status);
        line(out, "TRANSP:TRANSPARENT");
        line(out, "END:VEVENT");
    }

    /** Escapes TEXT values (RFC 5545 3.3.11). */
    static String text(String s) {
        return s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r", "").replace("\n", "\\n");
    }

    /** Appends a content line, folded at 75 octets (RFC 5545 3.1), with CRLF. */
    static void line(StringBuilder out, String content) {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= 75) {
            out.append(content).append("\r\n");
            return;
        }
        StringBuilder chunk = new StringBuilder();
        int size = 0;
        int limit = 75;
        for (int i = 0; i < content.length(); ) {
            int cp = content.codePointAt(i);
            String ch = new String(Character.toChars(cp));
            int n = ch.getBytes(StandardCharsets.UTF_8).length;
            if (size + n > limit) {
                out.append(chunk).append("\r\n ");
                chunk.setLength(0);
                size = 0;
                limit = 74;
            }
            chunk.append(ch);
            size += n;
            i += Character.charCount(cp);
        }
        out.append(chunk).append("\r\n");
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
