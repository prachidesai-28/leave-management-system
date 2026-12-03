package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.hr.leave.engine.LeaveCalculator;
import com.hrp.hr.leave.engine.LeaveYear;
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
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Leave encashment: an employee asks to convert unused days of an encashable leave type (current leave year)
 * into pay. Department HR, or anyone who decides for the whole organization, approves it; approval debits the
 * balance with an ENCASHMENT ledger entry, which the payroll export reports in the month of approval.
 */
@Service
public class EncashmentService {

    private static final List<EncashmentRequest.Status> OPEN = List.of(EncashmentRequest.Status.PENDING);
    private static final List<EncashmentRequest.Status> COUNTED = List.of(EncashmentRequest.Status.PENDING, EncashmentRequest.Status.APPROVED);

    private final EncashmentRequestRepository requests;
    private final LeaveTypeRepository types;
    private final BalanceLedgerService ledger;
    private final CalendarService calendars;
    private final EmployeeDirectory directory;
    private final ApprovalRouting routing;
    private final AppUserRepository users;
    private final NotificationService notifications;
    private final AuditService audit;
    private final Clock clock;

    public EncashmentService(EncashmentRequestRepository requests, LeaveTypeRepository types, BalanceLedgerService ledger,
                             CalendarService calendars, EmployeeDirectory directory, ApprovalRouting routing, AppUserRepository users,
                             NotificationService notifications, AuditService audit, Clock clock) {
        this.requests = requests;
        this.types = types;
        this.ledger = ledger;
        this.calendars = calendars;
        this.directory = directory;
        this.routing = routing;
        this.users = users;
        this.notifications = notifications;
        this.audit = audit;
        this.clock = clock;
    }

    public record Option(UUID leaveTypeId, String code, String name, String color, int year, String yearLabel, BigDecimal available,
                         BigDecimal pending, BigDecimal encashedThisYear, BigDecimal maxDaysPerYear, BigDecimal minBalance,
                         BigDecimal maxNow) {}

    public record EncashmentView(UUID id, UUID employeeId, String employeeName, String departmentName, UUID leaveTypeId,
                                 String leaveTypeCode, String leaveTypeName, int year, String yearLabel, BigDecimal days, String reason,
                                 String status, String decidedBy, String decisionComment, Instant decidedAt, Instant createdAt,
                                 long version, boolean canDecide, boolean canCancel) {}

    public record Rule(UUID leaveTypeId, String code, String name, boolean active, boolean paid, boolean encashable,
                       BigDecimal maxDaysPerYear, BigDecimal minBalance) {}

    // ---------------------------------------------------------------- rules (HR setup)

    @Transactional(readOnly = true)
    public List<Rule> rules(CurrentUser user) {
        CurrentUserProvider.require(user, Permissions.LEAVE_CONFIG_MANAGE);
        return types.findByOrganizationIdOrderByCode(user.organizationId()).stream().map(EncashmentService::rule).toList();
    }

    @Transactional
    public Rule updateRule(CurrentUser user, UUID leaveTypeId, boolean encashable, BigDecimal maxDays, BigDecimal minBalance) {
        CurrentUserProvider.require(user, Permissions.LEAVE_CONFIG_MANAGE);
        LeaveType t = types.findByIdAndOrganizationId(leaveTypeId, user.organizationId()).orElseThrow(() -> ApiException.notFound("Leave type"));
        if (encashable && !t.isPaid()) throw ApiException.unprocessable("UNPAID_TYPE", "Unpaid leave cannot be encashed");
        if (maxDays != null && (maxDays.signum() <= 0 || !halfDays(maxDays) || maxDays.compareTo(new BigDecimal("365")) > 0)) {
            throw ApiException.badRequest("INVALID_MAX", "Yearly limit must be a positive number of half days (or empty for no limit)");
        }
        if (minBalance != null && (minBalance.signum() < 0 || !halfDays(minBalance) || minBalance.compareTo(new BigDecimal("365")) > 0)) {
            throw ApiException.badRequest("INVALID_MIN", "Days to keep must be zero or more, in half days");
        }
        t.setEncashment(encashable, maxDays, minBalance);
        types.save(t);
        audit.record(user, "leave.encashment.rule_updated", "leave_type", t.getId(), Map.of("code", t.getCode(), "encashable", encashable,
                "maxDays", maxDays == null ? "none" : maxDays.toPlainString(), "minBalance", minBalance == null ? "0" : minBalance.toPlainString()));
        return rule(t);
    }

    private static Rule rule(LeaveType t) {
        return new Rule(t.getId(), t.getCode(), t.getName(), t.isActive(), t.isPaid(), t.isEncashable(), t.getEncashMaxDays(), t.getEncashMinBalance());
    }

    // ---------------------------------------------------------------- employee

    /** Encashable leave types with the most the employee can encash right now. */
    @Transactional
    public List<Option> options(CurrentUser user) {
        CurrentUserProvider.require(user, Permissions.LEAVE_SELF);
        EmployeeRef emp = self(user);
        UUID org = user.organizationId();
        LeaveYear ly = calendars.leaveYear(org);
        LocalDate today = calendars.today(org);
        int year = ly.of(today);
        Map<UUID, BigDecimal> available = new HashMap<>();
        ledger.balancesFor(org, emp.id(), year, today).forEach(b -> available.put(b.leaveTypeId(), b.available()));
        List<Option> out = new ArrayList<>();
        for (LeaveType t : types.findByOrganizationIdAndActiveTrueOrderByCode(org)) {
            if (!t.isEncashable() || !available.containsKey(t.getId())) continue;
            out.add(option(t, emp.id(), year, ly.label(year), available.get(t.getId())));
        }
        return out;
    }

    private Option option(LeaveType t, UUID employeeId, int year, String label, BigDecimal available) {
        List<EncashmentRequest> counted = requests.findByEmployeeIdAndLeaveTypeIdAndLeaveYearAndStatusIn(employeeId, t.getId(), year, COUNTED);
        BigDecimal pending = sum(counted, EncashmentRequest.Status.PENDING);
        BigDecimal approved = sum(counted, EncashmentRequest.Status.APPROVED);
        BigDecimal byBalance = available.subtract(pending).subtract(t.getEncashMinBalance());
        BigDecimal max = t.getEncashMaxDays() == null ? byBalance : byBalance.min(t.getEncashMaxDays().subtract(approved).subtract(pending));
        max = floorHalf(max.max(BigDecimal.ZERO));
        return new Option(t.getId(), t.getCode(), t.getName(), t.getColor(), year, label, available, pending, approved,
                t.getEncashMaxDays(), t.getEncashMinBalance(), max);
    }

    @Transactional
    public EncashmentRequest request(CurrentUser user, UUID leaveTypeId, BigDecimal days, String reason) {
        CurrentUserProvider.require(user, Permissions.LEAVE_SELF);
        EmployeeRef emp = self(user);
        UUID org = user.organizationId();
        LeaveType t = types.findByIdAndOrganizationId(leaveTypeId, org).filter(LeaveType::isActive)
                .orElseThrow(() -> ApiException.notFound("Leave type"));
        if (!t.isEncashable()) throw ApiException.unprocessable("NOT_ENCASHABLE", t.getName() + " cannot be encashed");
        if (days == null || days.signum() <= 0 || !halfDays(days)) throw ApiException.badRequest("INVALID_DAYS", "Days must be positive, in half days");
        String note = reason == null || reason.isBlank() ? null : reason.trim();
        if (note != null && note.length() > 500) throw ApiException.badRequest("INVALID_REASON", "Reason is at most 500 characters");
        LeaveYear ly = calendars.leaveYear(org);
        LocalDate today = calendars.today(org);
        int year = ly.of(today);
        ledger.lockEmployee(emp.id());
        ledger.ensureAllocations(org, emp, t, year, today);
        LeaveBalance balance = ledger.lock(org, emp.id(), t.getId(), year);
        Option o = option(t, emp.id(), year, ly.label(year), balance.available());
        if (days.compareTo(o.maxNow()) > 0) {
            throw ApiException.unprocessable("OVER_LIMIT", "You can encash at most " + o.maxNow().stripTrailingZeros().toPlainString()
                    + " day(s) of " + t.getName() + " now" + limitHint(t));
        }
        EncashmentRequest e = new EncashmentRequest(org, emp.id(), t.getId(), year, days, note, clock.instant());
        requests.save(e);
        audit.record(user, "leave.encashment.requested", "encashment_request", e.getId(),
                Map.of("leaveType", t.getCode(), "days", days.toPlainString(), "year", year));
        for (UUID approver : approvers(org, emp)) {
            notifications.notify(org, approver, LeaveNotificationTemplates.ENCASHMENT_REQUESTED,
                    Map.of("employee", emp.fullName(), "days", days.stripTrailingZeros().toPlainString(), "type", t.getName()),
                    "/leave/encashment", "encash:req:" + e.getId() + ":" + approver);
        }
        return e;
    }

    private static String limitHint(LeaveType t) {
        List<String> parts = new ArrayList<>();
        if (t.getEncashMinBalance().signum() > 0) parts.add(t.getEncashMinBalance().stripTrailingZeros().toPlainString() + " day(s) must stay in the balance");
        if (t.getEncashMaxDays() != null) parts.add("the yearly limit is " + t.getEncashMaxDays().stripTrailingZeros().toPlainString() + " day(s)");
        return parts.isEmpty() ? "." : " (" + String.join("; ", parts) + ").";
    }

    @Transactional
    public EncashmentRequest cancel(CurrentUser user, UUID id, long version) {
        EncashmentRequest e = requests.findForUpdate(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Encashment request"));
        if (!e.getEmployeeId().equals(user.employeeId())) throw ApiException.notFound("Encashment request");
        checkVersion(e, version);
        e.cancel(clock.instant());
        audit.record(user, "leave.encashment.cancelled", "encashment_request", e.getId(), Map.of());
        return requests.save(e);
    }

    // ---------------------------------------------------------------- HR

    @Transactional
    public EncashmentRequest decide(CurrentUser user, UUID id, boolean approve, String comment, long version) {
        UUID org = user.organizationId();
        EncashmentRequest e = requests.findForUpdate(id, org).orElseThrow(() -> ApiException.notFound("Encashment request"));
        EmployeeRef emp = directory.find(org, e.getEmployeeId()).orElseThrow(() -> ApiException.notFound("Employee"));
        if (!canDecide(user, emp)) throw ApiException.forbidden("Only HR can decide encashment requests");
        checkVersion(e, version);
        String note = comment == null || comment.isBlank() ? null : comment.trim();
        if (!approve && note == null) throw ApiException.badRequest("COMMENT_REQUIRED", "Give a reason for rejecting");
        if (note != null && note.length() > 500) throw ApiException.badRequest("INVALID_COMMENT", "Comment is at most 500 characters");
        LeaveType t = types.findByIdAndOrganizationId(e.getLeaveTypeId(), org).orElseThrow(() -> ApiException.notFound("Leave type"));
        e.decide(approve, user.userId(), note, clock.instant());
        if (approve) {
            LocalDate today = calendars.today(org);
            ledger.lockEmployee(emp.id());
            ledger.ensureAllocations(org, emp, t, e.getLeaveYear(), calendars.leaveYear(org).asOf(e.getLeaveYear(), today));
            LeaveBalance balance = ledger.lock(org, emp.id(), t.getId(), e.getLeaveYear());
            if (balance.available().subtract(e.getDays()).compareTo(t.getEncashMinBalance()) < 0) {
                throw ApiException.unprocessable("INSUFFICIENT_BALANCE", emp.fullName() + " no longer has enough " + t.getName()
                        + " to encash " + e.getDays().stripTrailingZeros().toPlainString() + " day(s). Reject it instead.");
            }
            ledger.post(balance, TxType.ENCASHMENT, e.getDays().negate(), today, null,
                    "Encashed " + e.getDays().stripTrailingZeros().toPlainString() + " day(s)", "ENCASH:" + e.getId(), user.userId());
        }
        requests.save(e);
        audit.record(user, approve ? "leave.encashment.approved" : "leave.encashment.rejected", "encashment_request", e.getId(),
                note == null ? Map.of("days", e.getDays().toPlainString()) : Map.of("days", e.getDays().toPlainString(), "comment", note));
        if (emp.userId() != null) {
            notifications.notify(org, emp.userId(), approve ? LeaveNotificationTemplates.ENCASHMENT_APPROVED : LeaveNotificationTemplates.ENCASHMENT_REJECTED,
                    Map.of("days", e.getDays().stripTrailingZeros().toPlainString(), "type", t.getName(), "actor", user.displayName(),
                            "reason", note == null ? "-" : note),
                    "/leave/encashment", "encash:dec:" + e.getId());
        }
        return e;
    }

    // ---------------------------------------------------------------- queries

    @Transactional(readOnly = true)
    public List<EncashmentView> mine(CurrentUser user) {
        return views(user, requests.findByEmployeeIdOrderByCreatedAtDesc(self(user).id()));
    }

    @Transactional(readOnly = true)
    public List<EncashmentView> pendingForApprover(CurrentUser user) {
        List<EncashmentRequest> pending = requests.findByOrganizationIdAndStatusOrderByCreatedAt(user.organizationId(), EncashmentRequest.Status.PENDING);
        Map<UUID, EmployeeRef> emps = directory.byIds(user.organizationId(), pending.stream().map(EncashmentRequest::getEmployeeId).toList());
        return views(user, pending.stream().filter(e -> emps.get(e.getEmployeeId()) != null && canDecide(user, emps.get(e.getEmployeeId()))).toList());
    }

    @Transactional(readOnly = true)
    public EncashmentView view(CurrentUser user, EncashmentRequest e) {
        return views(user, List.of(e)).get(0);
    }

    private List<EncashmentView> views(CurrentUser user, List<EncashmentRequest> list) {
        if (list.isEmpty()) return List.of();
        UUID org = user.organizationId();
        LeaveYear ly = calendars.leaveYear(org);
        Map<UUID, EmployeeRef> emps = directory.byIds(org, list.stream().map(EncashmentRequest::getEmployeeId).collect(Collectors.toSet()));
        Map<UUID, LeaveType> typeMap = types.findByOrganizationIdOrderByCode(org).stream().collect(Collectors.toMap(LeaveType::getId, t -> t));
        Map<UUID, String> names = users.findAllById(list.stream().map(EncashmentRequest::getDecidedBy).filter(Objects::nonNull).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(AppUser::getId, AppUser::getDisplayName));
        List<EncashmentView> out = new ArrayList<>();
        for (EncashmentRequest e : list) {
            EmployeeRef emp = emps.get(e.getEmployeeId());
            LeaveType t = typeMap.get(e.getLeaveTypeId());
            boolean pending = e.getStatus() == EncashmentRequest.Status.PENDING;
            out.add(new EncashmentView(e.getId(), e.getEmployeeId(), emp == null ? "?" : emp.fullName(), emp == null ? null : emp.departmentName(),
                    e.getLeaveTypeId(), t == null ? "?" : t.getCode(), t == null ? "?" : t.getName(), e.getLeaveYear(), ly.label(e.getLeaveYear()),
                    e.getDays(), e.getReason(), e.getStatus().name(), names.get(e.getDecidedBy()), e.getDecisionComment(), e.getDecidedAt(),
                    e.getCreatedAt(), e.getVersion(), pending && emp != null && canDecide(user, emp),
                    pending && e.getEmployeeId().equals(user.employeeId())));
        }
        return out;
    }

    /** Department HR (or a Super Admin when the department has none), or anyone who decides for the whole organization. Never the employee. */
    public boolean canDecide(CurrentUser user, EmployeeRef emp) {
        if (emp.userId() != null && emp.userId().equals(user.userId())) return false;
        if (user.has(Permissions.LEAVE_ORG_DECIDE)) return true;
        return approvers(user.organizationId(), emp).contains(user.userId());
    }

    private Set<UUID> approvers(UUID orgId, EmployeeRef emp) {
        Set<UUID> out = new LinkedHashSet<>(routing.approversFor(orgId, emp, ApprovalRouting.Approver.DEPARTMENT_HR));
        if (emp.userId() != null) out.remove(emp.userId());
        return out;
    }

    private EmployeeRef self(CurrentUser user) {
        if (user.employeeId() == null) throw ApiException.forbidden("No employee profile is linked to this account");
        return directory.find(user.organizationId(), user.employeeId()).orElseThrow(() -> ApiException.notFound("Employee"));
    }

    private static BigDecimal sum(List<EncashmentRequest> list, EncashmentRequest.Status status) {
        return list.stream().filter(e -> e.getStatus() == status).map(EncashmentRequest::getDays).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static boolean halfDays(BigDecimal v) {
        return v.remainder(LeaveCalculator.HALF).signum() == 0;
    }

    private static BigDecimal floorHalf(BigDecimal v) {
        return v.multiply(BigDecimal.valueOf(2)).setScale(0, RoundingMode.FLOOR).divide(BigDecimal.valueOf(2), 1, RoundingMode.UNNECESSARY);
    }

    private static void checkVersion(EncashmentRequest e, long version) {
        if (e.getVersion() != version) throw ApiException.conflict("STALE_DATA", "This encashment request was changed by someone else. Reload and try again.");
    }
}
