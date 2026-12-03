package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.hr.leave.engine.LeaveYear;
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
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Compensatory off: an employee who worked on a weekend or holiday asks for time off in lieu. Their reporting
 * manager or department HR approves it, which credits the comp-off leave type (code CO) in the ledger. Credit
 * that is still unused when it expires (comp_off_expiry_days after the worked date) lapses.
 */
@Service
public class CompOffService {

    public static final String COMP_OFF_CODE = "CO";
    private static final int MAX_AGE_DAYS = 60;
    private static final List<CompOffRequest.Status> ACTIVE = List.of(CompOffRequest.Status.PENDING, CompOffRequest.Status.APPROVED);

    private final CompOffRequestRepository requests;
    private final LeaveTypeRepository types;
    private final LeaveBalanceRepository balances;
    private final LeaveSettingsRepository settings;
    private final BalanceLedgerService ledger;
    private final CalendarService calendars;
    private final EmployeeDirectory directory;
    private final ApprovalRouting routing;
    private final AppUserRepository users;
    private final NotificationService notifications;
    private final AuditService audit;
    private final Clock clock;

    public CompOffService(CompOffRequestRepository requests, LeaveTypeRepository types, LeaveBalanceRepository balances,
                          LeaveSettingsRepository settings, BalanceLedgerService ledger, CalendarService calendars,
                          EmployeeDirectory directory, ApprovalRouting routing, AppUserRepository users,
                          NotificationService notifications, AuditService audit, Clock clock) {
        this.requests = requests;
        this.types = types;
        this.balances = balances;
        this.settings = settings;
        this.ledger = ledger;
        this.calendars = calendars;
        this.directory = directory;
        this.routing = routing;
        this.users = users;
        this.notifications = notifications;
        this.audit = audit;
        this.clock = clock;
    }

    public record CompOffView(UUID id, UUID employeeId, String employeeName, String departmentName, LocalDate workDate,
                              String dayKind, BigDecimal days, String reason, String status, String decidedBy, String decisionComment,
                              LocalDate expiresOn, boolean expired, java.time.Instant createdAt, long version, boolean canDecide,
                              boolean canCancel) {}

    // ---------------------------------------------------------------- employee

    @Transactional
    public CompOffRequest request(CurrentUser user, LocalDate workDate, BigDecimal days, String reason) {
        CurrentUserProvider.require(user, Permissions.LEAVE_SELF);
        EmployeeRef emp = self(user);
        LeaveType co = compOffType(user.organizationId());
        if (days == null || (days.compareTo(new BigDecimal("0.5")) != 0 && days.compareTo(BigDecimal.ONE) != 0)) {
            throw ApiException.badRequest("INVALID_DAYS", "Comp-off is a half day (0.5) or a full day (1)");
        }
        if (reason == null || reason.isBlank()) throw ApiException.badRequest("REASON_REQUIRED", "Say what you worked on");
        if (reason.length() > 500) throw ApiException.badRequest("INVALID_REASON", "Reason is at most 500 characters");
        LocalDate today = calendars.today(user.organizationId());
        if (workDate == null || workDate.isAfter(today)) throw ApiException.badRequest("INVALID_DATE", "Choose a date you have already worked");
        if (ChronoUnit.DAYS.between(workDate, today) > MAX_AGE_DAYS) {
            throw ApiException.badRequest("TOO_OLD", "Comp-off must be claimed within " + MAX_AGE_DAYS + " days of the day worked");
        }
        if (workDate.isBefore(emp.joinDate())) throw ApiException.badRequest("INVALID_DATE", "That date is before your join date");
        WorkingCalendar cal = calendars.calendar(user.organizationId(), workDate, workDate, emp.location());
        if (cal.isWorkingDay(workDate)) {
            throw ApiException.unprocessable("NOT_A_HOLIDAY", workDate + " is a normal working day. Comp-off is only for work on a weekend or holiday.");
        }
        if (requests.existsByEmployeeIdAndWorkDateAndStatusIn(emp.id(), workDate, ACTIVE)) {
            throw ApiException.conflict("COMP_OFF_EXISTS", "You already claimed comp-off for " + workDate);
        }
        CompOffRequest c = new CompOffRequest(user.organizationId(), emp.id(), workDate, days, reason.trim(), clock.instant());
        requests.save(c);
        audit.record(user, "leave.comp_off.requested", "comp_off_request", c.getId(),
                Map.of("workDate", workDate.toString(), "days", days.toPlainString(), "leaveType", co.getCode()));
        for (UUID approver : approvers(user.organizationId(), emp)) {
            notifications.notify(user.organizationId(), approver, LeaveNotificationTemplates.COMP_OFF_REQUESTED,
                    Map.of("employee", emp.fullName(), "days", days.stripTrailingZeros().toPlainString(), "date", workDate.toString()),
                    "/leave/comp-off", "compoff:req:" + c.getId() + ":" + approver);
        }
        return c;
    }

    @Transactional
    public CompOffRequest cancel(CurrentUser user, UUID id, long version) {
        CompOffRequest c = requests.findForUpdate(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Comp-off request"));
        if (!c.getEmployeeId().equals(user.employeeId())) throw ApiException.notFound("Comp-off request");
        checkVersion(c, version);
        c.cancel(clock.instant());
        audit.record(user, "leave.comp_off.cancelled", "comp_off_request", c.getId(), Map.of());
        return requests.save(c);
    }

    // ---------------------------------------------------------------- approver

    @Transactional
    public CompOffRequest decide(CurrentUser user, UUID id, boolean approve, String comment, long version) {
        UUID org = user.organizationId();
        CompOffRequest c = requests.findForUpdate(id, org).orElseThrow(() -> ApiException.notFound("Comp-off request"));
        EmployeeRef emp = directory.find(org, c.getEmployeeId()).orElseThrow(() -> ApiException.notFound("Employee"));
        if (!canDecide(user, emp)) throw ApiException.forbidden("Only the employee's manager or HR can decide this comp-off request");
        checkVersion(c, version);
        String note = comment == null || comment.isBlank() ? null : comment.trim();
        if (!approve && note == null) throw ApiException.badRequest("COMMENT_REQUIRED", "Give a reason for rejecting");
        if (note != null && note.length() > 500) throw ApiException.badRequest("INVALID_COMMENT", "Comment is at most 500 characters");
        int expiryDays = settings.findById(org).map(LeaveSettings::getCompOffExpiryDays).orElse(90);
        LocalDate expires = c.getWorkDate().plusDays(expiryDays);
        c.decide(approve, user.userId(), note, expires, clock.instant());
        requests.save(c);
        if (approve) credit(user, emp, c);
        audit.record(user, approve ? "leave.comp_off.approved" : "leave.comp_off.rejected", "comp_off_request", c.getId(),
                note == null ? Map.of() : Map.of("comment", note));
        if (emp.userId() != null) {
            notifications.notify(org, emp.userId(), approve ? LeaveNotificationTemplates.COMP_OFF_APPROVED : LeaveNotificationTemplates.COMP_OFF_REJECTED,
                    Map.of("days", c.getDays().stripTrailingZeros().toPlainString(), "date", c.getWorkDate().toString(),
                            "expires", expires.toString(), "actor", user.displayName(), "reason", note == null ? "-" : note),
                    "/leave/comp-off", "compoff:dec:" + c.getId());
        }
        return c;
    }

    private void credit(CurrentUser user, EmployeeRef emp, CompOffRequest c) {
        UUID org = user.organizationId();
        LeaveType co = compOffType(org);
        LeaveYear ly = calendars.leaveYear(org);
        int year = ly.of(c.getWorkDate());
        ledger.lockEmployee(emp.id());
        LocalDate today = calendars.today(org);
        ledger.ensureAllocations(org, emp, co, year, ly.asOf(year, today));
        LeaveBalance balance = ledger.lock(org, emp.id(), co.getId(), year);
        ledger.post(balance, TxType.ADJUSTMENT, c.getDays(), c.getWorkDate(), null,
                "Comp-off for work on " + c.getWorkDate(), "COMPOFF:" + c.getId(), user.userId());
    }

    /** Lapses unused comp-off whose expiry date has passed. Idempotent; returns how many claims were processed. */
    @Transactional
    public int expire(UUID orgId) {
        LocalDate today = calendars.today(orgId);
        LeaveType co = types.findByOrganizationIdAndCodeIgnoreCase(orgId, COMP_OFF_CODE).orElse(null);
        if (co == null) return 0;
        LeaveYear ly = calendars.leaveYear(orgId);
        int n = 0;
        for (CompOffRequest c : requests.findDueForExpiry(orgId, today)) {
            ledger.lockEmployee(c.getEmployeeId());
            int year = ly.of(c.getWorkDate());
            Optional<LeaveBalance> b = balances.findByEmployeeIdAndLeaveTypeIdAndYear(c.getEmployeeId(), co.getId(), year);
            if (b.isPresent()) {
                LeaveBalance balance = ledger.lock(orgId, c.getEmployeeId(), co.getId(), year);
                // Leave is taken from the oldest credit first, so this claim's unused part is at most what is still available.
                BigDecimal unused = balance.available().max(BigDecimal.ZERO).min(c.getDays());
                if (unused.signum() > 0) {
                    ledger.post(balance, TxType.EXPIRY, unused.negate(), c.getExpiresOn(), null,
                            "Unused comp-off for " + c.getWorkDate() + " expired on " + c.getExpiresOn(), "COMPOFFEXP:" + c.getId(), null);
                }
            }
            c.markExpired();
            requests.save(c);
            audit.recordSystem(orgId, "leave.comp_off.expired", "comp_off_request", c.getId(), Map.of("workDate", c.getWorkDate().toString()));
            n++;
        }
        return n;
    }

    // ---------------------------------------------------------------- queries

    @Transactional(readOnly = true)
    public List<CompOffView> mine(CurrentUser user) {
        EmployeeRef emp = self(user);
        return views(user, requests.findByEmployeeIdOrderByWorkDateDesc(emp.id()));
    }

    @Transactional(readOnly = true)
    public List<CompOffView> pendingForApprover(CurrentUser user) {
        List<CompOffRequest> pending = requests.findByOrganizationIdAndStatusOrderByCreatedAt(user.organizationId(), CompOffRequest.Status.PENDING);
        Map<UUID, EmployeeRef> emps = directory.byIds(user.organizationId(), pending.stream().map(CompOffRequest::getEmployeeId).toList());
        List<CompOffRequest> mine = pending.stream().filter(c -> emps.get(c.getEmployeeId()) != null && canDecide(user, emps.get(c.getEmployeeId()))).toList();
        return views(user, mine);
    }

    @Transactional(readOnly = true)
    public CompOffView view(CurrentUser user, CompOffRequest c) {
        return views(user, List.of(c)).get(0);
    }

    private List<CompOffView> views(CurrentUser user, List<CompOffRequest> list) {
        if (list.isEmpty()) return List.of();
        UUID org = user.organizationId();
        Map<UUID, EmployeeRef> emps = directory.byIds(org, list.stream().map(CompOffRequest::getEmployeeId).collect(Collectors.toSet()));
        Map<UUID, String> names = users.findAllById(list.stream().map(CompOffRequest::getDecidedBy).filter(Objects::nonNull).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(AppUser::getId, AppUser::getDisplayName));
        LocalDate min = list.stream().map(CompOffRequest::getWorkDate).min(LocalDate::compareTo).orElseThrow();
        LocalDate max = list.stream().map(CompOffRequest::getWorkDate).max(LocalDate::compareTo).orElseThrow();
        Map<String, WorkingCalendar> cals = new HashMap<>();
        List<CompOffView> out = new ArrayList<>();
        for (CompOffRequest c : list) {
            EmployeeRef e = emps.get(c.getEmployeeId());
            String loc = e == null || e.location() == null ? "" : e.location().toLowerCase(Locale.ROOT);
            WorkingCalendar cal = cals.computeIfAbsent(loc, l -> calendars.calendar(org, min, max, l.isEmpty() ? null : l));
            String kind = cal.isHoliday(c.getWorkDate()) ? "Holiday: " + cal.holidays().get(c.getWorkDate())
                    : cal.isWeekend(c.getWorkDate()) ? "Weekend" : "Working day";
            boolean pending = c.getStatus() == CompOffRequest.Status.PENDING;
            out.add(new CompOffView(c.getId(), c.getEmployeeId(), e == null ? "?" : e.fullName(), e == null ? null : e.departmentName(),
                    c.getWorkDate(), kind, c.getDays(), c.getReason(), c.getStatus().name(), names.get(c.getDecidedBy()), c.getDecisionComment(),
                    c.getExpiresOn(), c.isExpired(), c.getCreatedAt(), c.getVersion(),
                    pending && e != null && canDecide(user, e), pending && c.getEmployeeId().equals(user.employeeId())));
        }
        return out;
    }

    /** Manager, department HR (or a Super Admin when the department has none), or anyone who decides for the whole organization. */
    public boolean canDecide(CurrentUser user, EmployeeRef emp) {
        if (emp.userId() != null && emp.userId().equals(user.userId())) return false;
        if (user.has(Permissions.LEAVE_ORG_DECIDE)) return true;
        return approvers(user.organizationId(), emp).contains(user.userId());
    }

    private Set<UUID> approvers(UUID orgId, EmployeeRef emp) {
        Set<UUID> out = new LinkedHashSet<>(routing.approversFor(orgId, emp, ApprovalRouting.Approver.REPORTING_MANAGER));
        out.addAll(routing.approversFor(orgId, emp, ApprovalRouting.Approver.DEPARTMENT_HR));
        return out;
    }

    private LeaveType compOffType(UUID orgId) {
        return types.findByOrganizationIdAndCodeIgnoreCase(orgId, COMP_OFF_CODE).filter(LeaveType::isActive)
                .orElseThrow(() -> ApiException.unprocessable("COMP_OFF_NOT_OFFERED",
                        "Your organization has no active Compensatory Off (CO) leave type. Ask HR to add one."));
    }

    private EmployeeRef self(CurrentUser user) {
        if (user.employeeId() == null) throw ApiException.forbidden("No employee profile is linked to this account");
        return directory.find(user.organizationId(), user.employeeId()).orElseThrow(() -> ApiException.notFound("Employee"));
    }

    private static void checkVersion(CompOffRequest c, long version) {
        if (c.getVersion() != version) throw ApiException.conflict("STALE_DATA", "This comp-off request was changed by someone else. Reload and try again.");
    }
}
