package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.domain.LeaveException.Severity;
import com.hrp.hr.leave.domain.LeaveException.Status;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Rule-based detection of objective conditions needing HR attention. Each exception carries its
 * reason and evidence. Exceptions describe data, never a person's character or intent, and medical
 * leave frequency is never treated as an exception.
 */
@Service
public class LeaveExceptionService {

    private final LeaveExceptionRepository exceptions;
    private final LeaveRequestRepository requests;
    private final LeaveTypeRepository types;
    private final LeaveDocumentRepository documents;
    private final LeaveBalanceTransactionRepository ledgerRepo;
    private final LeaveBalanceRepository balances;
    private final LeavePolicyRepository policies;
    private final BalanceLedgerService ledger;
    private final LeaveValidationService validation;
    private final LeaveConfigService config;
    private final EmployeeDirectory directory;
    private final StaffingConflictService staffing;
    private final CalendarService calendars;
    private final AuditService audit;
    private final Clock clock;

    public LeaveExceptionService(LeaveExceptionRepository exceptions, LeaveRequestRepository requests, LeaveTypeRepository types,
                                 LeaveDocumentRepository documents, LeaveBalanceTransactionRepository ledgerRepo,
                                 LeaveBalanceRepository balances, LeavePolicyRepository policies, BalanceLedgerService ledger,
                                 LeaveValidationService validation, LeaveConfigService config, EmployeeDirectory directory,
                                 StaffingConflictService staffing, CalendarService calendars, AuditService audit, Clock clock) {
        this.exceptions = exceptions;
        this.requests = requests;
        this.types = types;
        this.documents = documents;
        this.ledgerRepo = ledgerRepo;
        this.balances = balances;
        this.policies = policies;
        this.ledger = ledger;
        this.validation = validation;
        this.config = config;
        this.directory = directory;
        this.staffing = staffing;
        this.calendars = calendars;
        this.audit = audit;
        this.clock = clock;
    }

    public record DetectionResult(int open, int created, int autoResolved) {}

    private record Finding(String type, Severity severity, String subjectType, String subjectId, UUID employeeId,
                           String title, String reason, Map<String, Object> evidence) {
        String key(UUID orgId) { return orgId + ":" + type + ":" + subjectType + ":" + subjectId; }
    }

    /** Runs all detection rules for an organization and reconciles the exception queue. */
    @Transactional
    public DetectionResult detect(UUID orgId) {
        Instant now = clock.instant();
        LocalDate today = calendars.today(orgId);
        LeaveSettings settings = config.settings(orgId);
        Map<UUID, LeaveType> typeMap = types.findByOrganizationIdOrderByCode(orgId).stream().collect(Collectors.toMap(LeaveType::getId, t -> t));
        List<LeaveRequest> pending = requests.findByOrganizationIdAndStatusOrderBySubmittedAtAsc(orgId, LeaveStatus.PENDING);
        Map<UUID, EmployeeRef> emps = directory.byIds(orgId, pending.stream().map(LeaveRequest::getEmployeeId).toList());
        List<Finding> findings = new ArrayList<>();

        for (LeaveRequest r : pending) {
            EmployeeRef e = emps.get(r.getEmployeeId());
            LeaveType t = typeMap.get(r.getLeaveTypeId());
            String who = e == null ? "an employee" : e.fullName();
            String dates = r.getStartDate() + (r.getEndDate().equals(r.getStartDate()) ? "" : " to " + r.getEndDate());

            long age = r.getSubmittedAt() == null ? 0 : ChronoUnit.HOURS.between(r.getSubmittedAt(), now);
            long daysToStart = ChronoUnit.DAYS.between(today, r.getStartDate());
            if (age > settings.getApprovalSlaHours() || daysToStart <= 2) {
                Severity sev = (age > 2L * settings.getApprovalSlaHours() || daysToStart <= 0) ? Severity.HIGH : Severity.MEDIUM;
                findings.add(new Finding("PENDING_REVIEW_DEADLINE", sev, "leave_request", r.getId().toString(), r.getEmployeeId(),
                        "Pending " + t.getCode() + " request needs a decision (" + who + ", " + dates + ")",
                        age > settings.getApprovalSlaHours()
                                ? "Pending for " + age + " hours; the approval SLA is " + settings.getApprovalSlaHours() + " hours."
                                : "Leave starts in " + Math.max(0, daysToStart) + " day(s) and is still pending.",
                        Map.of("ageHours", age, "slaHours", settings.getApprovalSlaHours(), "daysUntilStart", daysToStart,
                                "requestId", r.getId().toString())));
            }

            if (e == null || e.managerId() == null || directory.find(orgId, e.managerId()).map(m -> !m.active() || m.userId() == null).orElse(true)) {
                findings.add(new Finding("UNASSIGNED_APPROVER", Severity.HIGH, "leave_request", r.getId().toString(), r.getEmployeeId(),
                        "No active manager can approve " + who + "'s request",
                        "The employee has no active manager with a login, so the request is routed to HR administrators.",
                        Map.of("requestId", r.getId().toString(), "managerId", e == null || e.managerId() == null ? "none" : e.managerId().toString())));
            }

            if (e != null) {
                boolean docs = documents.countByLeaveRequestId(r.getId()) > 0;
                LeaveValidationService.Evaluation eval = validation.evaluate(orgId, e, t, r.getStartDate(), r.getEndDate(),
                        r.getStartPortion(), r.getEndPortion(), r.getHours(), r.getId(), docs, LeaveValidationService.Mode.APPROVAL);
                if (eval.documentRequired() && !docs) {
                    findings.add(new Finding("MISSING_DOCUMENT", Severity.MEDIUM, "leave_request", r.getId().toString(), r.getEmployeeId(),
                            "Required supporting document missing (" + who + ", " + t.getCode() + ")",
                            "Policy v" + eval.policy().getVersionNo() + " requires a document for requests over "
                                    + eval.policy().getDocumentRequiredAfterDays().stripTrailingZeros().toPlainString() + " day(s); none is attached.",
                            Map.of("requestId", r.getId().toString(), "chargeableDays", r.getChargeableDays().toPlainString())));
                }
                List<LeaveValidationService.PolicyCheck> fails = eval.failures().stream()
                        .filter(c -> !c.code().equals("DOCUMENT_REQUIRED")).toList();
                if (!fails.isEmpty()) {
                    findings.add(new Finding("POLICY_VALIDATION_FAILURE", Severity.HIGH, "leave_request", r.getId().toString(), r.getEmployeeId(),
                            "Pending request no longer passes policy checks (" + who + ")",
                            fails.stream().map(LeaveValidationService.PolicyCheck::message).collect(Collectors.joining("; ")),
                            Map.of("requestId", r.getId().toString(), "failedChecks", fails.stream().map(LeaveValidationService.PolicyCheck::code).toList())));
                }
                List<LeaveRequest> same = requests.findSameDates(r.getEmployeeId(), r.getLeaveTypeId(), r.getStartDate(), r.getEndDate(), r.getId())
                        .stream().filter(o -> o.getStatus() == LeaveStatus.REJECTED
                                && o.getDecidedAt() != null && o.getDecidedAt().isAfter(now.minus(30, ChronoUnit.DAYS))).toList();
                if (!same.isEmpty()) {
                    findings.add(new Finding("POTENTIAL_DUPLICATE", Severity.LOW, "leave_request", r.getId().toString(), r.getEmployeeId(),
                            "Resubmission of recently rejected dates (" + who + ")",
                            "A request for the same type and dates was rejected within the last 30 days. Review the earlier decision for context.",
                            Map.of("requestId", r.getId().toString(), "previousRequestId", same.get(0).getId().toString())));
                }
                CurrentUser system = systemUser(orgId);
                List<StaffingConflictService.GroupDay> impact = staffing.impactOf(system, r).stream().filter(StaffingConflictService.GroupDay::conflict).toList();
                if (!impact.isEmpty()) {
                    StaffingConflictService.GroupDay worst = impact.get(0);
                    findings.add(new Finding("STAFFING_CONFLICT", Severity.MEDIUM, "leave_request", r.getId().toString(), r.getEmployeeId(),
                            "Approving would breach staffing rules in " + worst.groupName(),
                            worst.explanation() + " on " + worst.date() + (impact.size() > 1 ? " (and " + (impact.size() - 1) + " more day(s))" : ""),
                            Map.of("requestId", r.getId().toString(), "date", worst.date().toString(), "headcount", worst.headcount(),
                                    "absent", worst.absent().toPlainString(), "threshold", String.valueOf(worst.thresholdPercent()))));
                }
            }
        }

        // Unusual administrative adjustments
        for (LeaveBalanceTransaction t : ledgerRepo.recentOfType(orgId, TxType.ADJUSTMENT, now.minus(30, ChronoUnit.DAYS))) {
            if (t.getAmount().abs().compareTo(settings.getLargeAdjustmentThreshold()) >= 0) {
                LeaveBalance b = balances.findById(t.getBalanceId()).orElseThrow();
                findings.add(new Finding("LARGE_ADJUSTMENT", Severity.MEDIUM, "ledger_entry", t.getId().toString(), b.getEmployeeId(),
                        "Large balance adjustment of " + t.getAmount().stripTrailingZeros().toPlainString() + " day(s)",
                        "Adjustments of " + settings.getLargeAdjustmentThreshold().stripTrailingZeros().toPlainString()
                                + " or more days are flagged for a second review. Reason given: " + Objects.toString(t.getReason(), "-"),
                        Map.of("amount", t.getAmount().toPlainString(), "year", b.getYear(), "adjustedBy", String.valueOf(t.getCreatedBy()))));
            }
        }

        // Ledger reconciliation and negative balances
        int leaveYear = calendars.leaveYear(orgId).of(today);
        for (BalanceLedgerService.Discrepancy d : ledger.reconcile(orgId, leaveYear)) {
            findings.add(new Finding("BALANCE_DISCREPANCY", Severity.HIGH, "leave_balance", d.balanceId() + ":" + d.bucket(), d.employeeId(),
                    "Balance does not match its ledger (" + d.bucket().toLowerCase() + ")",
                    "Cached value " + d.cached().toPlainString() + " differs from ledger total " + d.ledger().toPlainString() + ".",
                    Map.of("balanceId", d.balanceId().toString(), "cached", d.cached().toPlainString(), "ledger", d.ledger().toPlainString())));
        }
        for (LeaveBalance b : balances.findByOrganizationIdAndYear(orgId, leaveYear)) {
            if (b.available().signum() < 0) {
                boolean allowed = policies.findEffective(b.getLeaveTypeId(), today).stream().findFirst().map(LeavePolicy::isAllowNegative).orElse(false);
                if (!allowed) {
                    findings.add(new Finding("BALANCE_DISCREPANCY", Severity.MEDIUM, "leave_balance", b.getId() + ":NEGATIVE", b.getEmployeeId(),
                            "Negative " + typeMap.get(b.getLeaveTypeId()).getCode() + " balance",
                            "Available balance is " + b.available().toPlainString() + " but the policy does not allow negative balances.",
                            Map.of("balanceId", b.getId().toString(), "available", b.available().toPlainString())));
                }
            }
        }

        // Reconcile queue
        int created = 0;
        Set<String> seen = new HashSet<>();
        for (Finding f : findings) {
            String key = f.key(orgId);
            if (!seen.add(key)) continue;
            Optional<LeaveException> existing = exceptions.findByDedupeKey(key);
            if (existing.isPresent()) {
                LeaveException ex = existing.get();
                if (ex.getStatus() != Status.DISMISSED) ex.refresh(f.severity(), f.title(), f.reason(), f.evidence(), now);
                exceptions.save(ex);
            } else {
                exceptions.save(new LeaveException(orgId, f.type(), f.severity(), f.subjectType(), f.subjectId(), f.employeeId(),
                        f.title(), f.reason(), f.evidence(), key, now));
                created++;
            }
        }
        int resolved = 0;
        for (LeaveException ex : exceptions.findByOrganizationIdAndStatusIn(orgId, List.of(Status.OPEN, Status.ACKNOWLEDGED))) {
            if (!seen.contains(ex.getDedupeKey())) {
                ex.close(Status.RESOLVED, null, "Condition no longer present (automatically resolved)", now);
                exceptions.save(ex);
                resolved++;
            }
        }
        int open = exceptions.findByOrganizationIdAndStatusIn(orgId, List.of(Status.OPEN, Status.ACKNOWLEDGED)).size();
        return new DetectionResult(open, created, resolved);
    }

    @Transactional(readOnly = true)
    public List<LeaveException> list(CurrentUser user, Collection<Status> statuses, String type) {
        CurrentUserProvider.require(user, Permissions.LEAVE_EXCEPTION_MANAGE);
        Comparator<LeaveException> order = Comparator.comparing((LeaveException e) -> e.getSeverity().ordinal()).reversed()
                .thenComparing(LeaveException::getDetectedAt, Comparator.reverseOrder());
        return exceptions.search(user.organizationId(), statuses, type).stream().sorted(order).toList();
    }

    @Transactional
    public LeaveException updateStatus(CurrentUser user, UUID id, Status target, String note, long version) {
        CurrentUserProvider.require(user, Permissions.LEAVE_EXCEPTION_MANAGE);
        LeaveException ex = exceptions.findByIdAndOrganizationId(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Exception"));
        if (ex.getVersion() != version) throw ApiException.conflict("STALE_DATA", "This exception changed since you loaded it.");
        if (target == Status.OPEN) throw ApiException.badRequest("INVALID_STATUS", "Use acknowledge, resolve or dismiss");
        if ((target == Status.RESOLVED || target == Status.DISMISSED) && (note == null || note.isBlank())) {
            throw ApiException.badRequest("NOTE_REQUIRED", "A resolution note is required");
        }
        ex.close(target, user.userId(), note == null ? null : note.trim(), clock.instant());
        exceptions.save(ex);
        audit.record(user, "leave.exception." + target.name().toLowerCase(), "leave_exception", id, Map.of("type", ex.getType()));
        return ex;
    }

    /** Synthetic principal for system jobs (organization-wide read, never used for writes on behalf of users). */
    static CurrentUser systemUser(UUID orgId) {
        return new CurrentUser(new UUID(0, 0), orgId, null, "system", "System",
                Set.of(), Set.of(Permissions.LEAVE_ORG_READ, Permissions.EMPLOYEE_ORG_READ));
    }
}
