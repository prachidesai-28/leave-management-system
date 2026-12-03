package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.hr.leave.engine.WorkingCalendar;
import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.notifications.NotificationService;
import com.hrp.platform.security.AppUser;
import com.hrp.platform.security.AppUserRepository;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Work from home (WFH) and on-duty (OD: official work away from the office, such as a client visit or training).
 * Neither is leave, so no balance is charged; the reporting manager (or department HR when there is none)
 * approves. An optional organization limit caps WFH working days per employee per calendar month.
 */
@Service
public class WorkRequestService {

    private static final int MAX_SPAN_DAYS = 31;
    private static final int MAX_PAST_DAYS = 30;
    private static final List<WorkRequest.Status> ACTIVE = List.of(WorkRequest.Status.PENDING, WorkRequest.Status.APPROVED);

    private final WorkRequestRepository requests;
    private final LeaveRequestRepository leaveRequests;
    private final LeaveConfigService config;
    private final CalendarService calendars;
    private final EmployeeDirectory directory;
    private final ApprovalRouting routing;
    private final LeaveAccess access;
    private final AppUserRepository users;
    private final NotificationService notifications;
    private final AuditService audit;
    private final Clock clock;

    public WorkRequestService(WorkRequestRepository requests, LeaveRequestRepository leaveRequests, LeaveConfigService config,
                              CalendarService calendars, EmployeeDirectory directory, ApprovalRouting routing, LeaveAccess access,
                              AppUserRepository users, NotificationService notifications, AuditService audit, Clock clock) {
        this.requests = requests;
        this.leaveRequests = leaveRequests;
        this.config = config;
        this.calendars = calendars;
        this.directory = directory;
        this.routing = routing;
        this.access = access;
        this.users = users;
        this.notifications = notifications;
        this.audit = audit;
        this.clock = clock;
    }

    public record WorkView(UUID id, UUID employeeId, String employeeName, String departmentName, String kind, LocalDate startDate,
                           LocalDate endDate, BigDecimal days, String place, String reason, String status, String decidedBy,
                           String decisionComment, Instant createdAt, long version, boolean canDecide, boolean canCancel) {}

    public record Policy(Integer wfhDaysPerMonth, BigDecimal wfhUsedThisMonth) {}

    // ---------------------------------------------------------------- policy

    @Transactional
    public Policy policy(CurrentUser user) {
        UUID org = user.organizationId();
        Integer limit = config.settings(org).getWfhDaysPerMonth();
        BigDecimal used = BigDecimal.ZERO;
        if (user.employeeId() != null) {
            EmployeeRef emp = self(user);
            used = wfhDaysIn(emp, YearMonth.from(calendars.today(org)), null);
        }
        return new Policy(limit, used);
    }

    @Transactional
    public Policy updatePolicy(CurrentUser user, Integer wfhDaysPerMonth) {
        CurrentUserProvider.require(user, Permissions.LEAVE_CONFIG_MANAGE);
        if (wfhDaysPerMonth != null && (wfhDaysPerMonth < 0 || wfhDaysPerMonth > 31)) {
            throw ApiException.badRequest("INVALID_LIMIT", "Monthly WFH limit must be 0 to 31 days, or empty for no limit");
        }
        LeaveSettings s = config.settings(user.organizationId());
        s.setWfhDaysPerMonth(wfhDaysPerMonth);
        audit.record(user, "leave.work.policy_updated", "leave_settings", user.organizationId(),
                Map.of("wfhDaysPerMonth", wfhDaysPerMonth == null ? "none" : wfhDaysPerMonth));
        return policy(user);
    }

    // ---------------------------------------------------------------- employee

    @Transactional
    public WorkRequest request(CurrentUser user, WorkRequest.Kind kind, LocalDate start, LocalDate end, String place, String reason) {
        CurrentUserProvider.require(user, Permissions.LEAVE_SELF);
        EmployeeRef emp = self(user);
        UUID org = user.organizationId();
        if (kind == null) throw ApiException.badRequest("INVALID_KIND", "Choose work from home or on duty");
        if (start == null || end == null || end.isBefore(start)) throw ApiException.badRequest("INVALID_DATES", "End date must be on or after the start date");
        if (ChronoUnit.DAYS.between(start, end) + 1 > MAX_SPAN_DAYS) {
            throw ApiException.badRequest("TOO_LONG", "A single request can cover at most " + MAX_SPAN_DAYS + " days");
        }
        LocalDate today = calendars.today(org);
        if (start.isBefore(today.minusDays(MAX_PAST_DAYS))) {
            throw ApiException.badRequest("TOO_OLD", "Requests can be backdated by at most " + MAX_PAST_DAYS + " days");
        }
        if (start.isBefore(emp.joinDate())) throw ApiException.badRequest("INVALID_DATES", "That date is before your join date");
        String why = reason == null ? "" : reason.trim();
        if (why.isEmpty()) throw ApiException.badRequest("REASON_REQUIRED", "Say what you will be working on");
        if (why.length() > 500) throw ApiException.badRequest("INVALID_REASON", "Reason is at most 500 characters");
        String where = place == null || place.isBlank() ? null : place.trim();
        if (where != null && where.length() > 120) throw ApiException.badRequest("INVALID_PLACE", "Place is at most 120 characters");
        if (kind == WorkRequest.Kind.ON_DUTY && where == null) throw ApiException.badRequest("PLACE_REQUIRED", "Say where you will be on duty");

        WorkingCalendar cal = calendars.calendar(org, start, end, emp.location());
        BigDecimal days = BigDecimal.valueOf(start.datesUntil(end.plusDays(1)).filter(cal::isWorkingDay).count());
        if (days.signum() == 0) throw ApiException.unprocessable("NO_WORKING_DAYS", "These dates have no working days");
        if (!requests.findOverlapping(emp.id(), start, end, ACTIVE).isEmpty()) {
            throw ApiException.conflict("OVERLAP", "You already have a WFH or on-duty request on some of these dates");
        }
        if (!leaveRequests.findOverlapping(emp.id(), start, end, List.of(LeaveStatus.PENDING, LeaveStatus.APPROVED)).isEmpty()) {
            throw ApiException.unprocessable("ON_LEAVE", "You have leave on some of these dates. Change or cancel the leave first.");
        }
        if (kind == WorkRequest.Kind.WFH) checkMonthlyLimit(emp, start, end, cal);

        WorkRequest w = new WorkRequest(org, emp.id(), kind, start, end, days, where, why, clock.instant());
        requests.save(w);
        audit.record(user, "leave.work.requested", "work_request", w.getId(),
                Map.of("kind", kind.name(), "start", start.toString(), "end", end.toString(), "days", days.toPlainString()));
        for (UUID approver : approvers(org, emp)) {
            notifications.notify(org, approver, LeaveNotificationTemplates.WORK_REQUESTED,
                    Map.of("employee", emp.fullName(), "kind", label(kind), "days", days.toPlainString(), "start", start.toString(), "end", end.toString()),
                    "/leave/work", "work:req:" + w.getId() + ":" + approver);
        }
        return w;
    }

    private void checkMonthlyLimit(EmployeeRef emp, LocalDate start, LocalDate end, WorkingCalendar cal) {
        Integer limit = config.settings(emp.organizationId()).getWfhDaysPerMonth();
        if (limit == null) return;
        Map<YearMonth, Long> wanted = start.datesUntil(end.plusDays(1)).filter(cal::isWorkingDay)
                .collect(Collectors.groupingBy(YearMonth::from, TreeMap::new, Collectors.counting()));
        for (Map.Entry<YearMonth, Long> m : wanted.entrySet()) {
            BigDecimal used = wfhDaysIn(emp, m.getKey(), null);
            if (used.add(BigDecimal.valueOf(m.getValue())).compareTo(BigDecimal.valueOf(limit)) > 0) {
                throw ApiException.unprocessable("WFH_LIMIT", "Work from home is limited to " + limit + " day(s) a month. You already have "
                        + used.stripTrailingZeros().toPlainString() + " in " + m.getKey() + ".");
            }
        }
    }

    /** Working days of pending and approved WFH that fall in {@code month}. */
    private BigDecimal wfhDaysIn(EmployeeRef emp, YearMonth month, UUID excludeId) {
        LocalDate from = month.atDay(1);
        LocalDate to = month.atEndOfMonth();
        List<WorkRequest> found = requests.findOverlapping(emp.id(), from, to, ACTIVE).stream()
                .filter(w -> w.getKind() == WorkRequest.Kind.WFH && !w.getId().equals(excludeId)).toList();
        if (found.isEmpty()) return BigDecimal.ZERO;
        WorkingCalendar cal = calendars.calendar(emp.organizationId(), from, to, emp.location());
        long n = found.stream().mapToLong(w -> {
            LocalDate s = w.getStartDate().isBefore(from) ? from : w.getStartDate();
            LocalDate e = w.getEndDate().isAfter(to) ? to : w.getEndDate();
            return s.datesUntil(e.plusDays(1)).filter(cal::isWorkingDay).count();
        }).sum();
        return BigDecimal.valueOf(n);
    }

    @Transactional
    public WorkRequest cancel(CurrentUser user, UUID id, long version) {
        WorkRequest w = requests.findForUpdate(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Request"));
        if (!w.getEmployeeId().equals(user.employeeId())) throw ApiException.notFound("Request");
        checkVersion(w, version);
        w.cancel(calendars.today(user.organizationId()), clock.instant());
        audit.record(user, "leave.work.cancelled", "work_request", w.getId(), Map.of());
        return requests.save(w);
    }

    // ---------------------------------------------------------------- approver

    @Transactional
    public WorkRequest decide(CurrentUser user, UUID id, boolean approve, String comment, long version) {
        UUID org = user.organizationId();
        WorkRequest w = requests.findForUpdate(id, org).orElseThrow(() -> ApiException.notFound("Request"));
        EmployeeRef emp = directory.find(org, w.getEmployeeId()).orElseThrow(() -> ApiException.notFound("Employee"));
        if (!canDecide(user, emp)) throw ApiException.forbidden("Only the employee's manager or HR can decide this request");
        checkVersion(w, version);
        String note = comment == null || comment.isBlank() ? null : comment.trim();
        if (!approve && note == null) throw ApiException.badRequest("COMMENT_REQUIRED", "Give a reason for rejecting");
        if (note != null && note.length() > 500) throw ApiException.badRequest("INVALID_COMMENT", "Comment is at most 500 characters");
        w.decide(approve, user.userId(), note, clock.instant());
        requests.save(w);
        audit.record(user, approve ? "leave.work.approved" : "leave.work.rejected", "work_request", w.getId(),
                note == null ? Map.of() : Map.of("comment", note));
        if (emp.userId() != null) {
            notifications.notify(org, emp.userId(), approve ? LeaveNotificationTemplates.WORK_APPROVED : LeaveNotificationTemplates.WORK_REJECTED,
                    Map.of("kind", label(w.getKind()), "start", w.getStartDate().toString(), "end", w.getEndDate().toString(),
                            "actor", user.displayName(), "reason", note == null ? "-" : note),
                    "/leave/work", "work:dec:" + w.getId());
        }
        return w;
    }

    // ---------------------------------------------------------------- queries

    @Transactional(readOnly = true)
    public List<WorkView> mine(CurrentUser user) {
        return views(user, requests.findByEmployeeIdOrderByStartDateDesc(self(user).id()));
    }

    @Transactional(readOnly = true)
    public List<WorkView> pendingForApprover(CurrentUser user) {
        List<WorkRequest> pending = requests.findByOrganizationIdAndStatusOrderByCreatedAt(user.organizationId(), WorkRequest.Status.PENDING);
        Map<UUID, EmployeeRef> emps = directory.byIds(user.organizationId(), pending.stream().map(WorkRequest::getEmployeeId).toList());
        return views(user, pending.stream().filter(w -> emps.get(w.getEmployeeId()) != null && canDecide(user, emps.get(w.getEmployeeId()))).toList());
    }

    /** Approved WFH / on-duty of the people whose leave the user can see, overlapping the dates. */
    @Transactional(readOnly = true)
    public List<WorkView> team(CurrentUser user, LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from) || ChronoUnit.DAYS.between(from, to) > 92) {
            throw ApiException.badRequest("INVALID_DATES", "Choose a range of at most 3 months");
        }
        Set<UUID> ids = access.readableEmployees(user)
                .orElseGet(() -> directory.all(user.organizationId(), true).stream().map(EmployeeRef::id).collect(Collectors.toSet()));
        if (ids.isEmpty()) return List.of();
        return views(user, requests.findInRangeForEmployees(user.organizationId(), ids, List.of(WorkRequest.Status.APPROVED), from, to));
    }

    @Transactional(readOnly = true)
    public WorkView view(CurrentUser user, WorkRequest w) {
        return views(user, List.of(w)).get(0);
    }

    private List<WorkView> views(CurrentUser user, List<WorkRequest> list) {
        if (list.isEmpty()) return List.of();
        UUID org = user.organizationId();
        LocalDate today = calendars.today(org);
        Map<UUID, EmployeeRef> emps = directory.byIds(org, list.stream().map(WorkRequest::getEmployeeId).collect(Collectors.toSet()));
        Map<UUID, String> names = users.findAllById(list.stream().map(WorkRequest::getDecidedBy).filter(Objects::nonNull).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(AppUser::getId, AppUser::getDisplayName));
        List<WorkView> out = new ArrayList<>();
        for (WorkRequest w : list) {
            EmployeeRef e = emps.get(w.getEmployeeId());
            boolean pending = w.getStatus() == WorkRequest.Status.PENDING;
            boolean mine = w.getEmployeeId().equals(user.employeeId());
            boolean cancellable = pending || (w.getStatus() == WorkRequest.Status.APPROVED && w.getStartDate().isAfter(today));
            out.add(new WorkView(w.getId(), w.getEmployeeId(), e == null ? "?" : e.fullName(), e == null ? null : e.departmentName(),
                    w.getKind().name(), w.getStartDate(), w.getEndDate(), w.getDays(), w.getPlace(), w.getReason(), w.getStatus().name(),
                    names.get(w.getDecidedBy()), w.getDecisionComment(), w.getCreatedAt(), w.getVersion(),
                    pending && e != null && canDecide(user, e), mine && cancellable));
        }
        return out;
    }

    public boolean canDecide(CurrentUser user, EmployeeRef emp) {
        if (emp.userId() != null && emp.userId().equals(user.userId())) return false;
        if (user.has(Permissions.LEAVE_ORG_DECIDE)) return true;
        return approvers(user.organizationId(), emp).contains(user.userId());
    }

    /** The reporting manager, or department HR when the employee has no manager with a login. */
    private Set<UUID> approvers(UUID orgId, EmployeeRef emp) {
        Set<UUID> out = new LinkedHashSet<>(routing.approversFor(orgId, emp, ApprovalRouting.Approver.REPORTING_MANAGER));
        if (emp.userId() != null) out.remove(emp.userId());
        if (out.isEmpty()) out.addAll(routing.approversFor(orgId, emp, ApprovalRouting.Approver.DEPARTMENT_HR));
        if (emp.userId() != null) out.remove(emp.userId());
        return out;
    }

    private static String label(WorkRequest.Kind kind) {
        return kind == WorkRequest.Kind.WFH ? "work from home" : "on duty";
    }

    private EmployeeRef self(CurrentUser user) {
        if (user.employeeId() == null) throw ApiException.forbidden("No employee profile is linked to this account");
        return directory.find(user.organizationId(), user.employeeId()).orElseThrow(() -> ApiException.notFound("Employee"));
    }

    private static void checkVersion(WorkRequest w, long version) {
        if (w.getVersion() != version) throw ApiException.conflict("STALE_DATA", "This request was changed by someone else. Reload and try again.");
    }
}
