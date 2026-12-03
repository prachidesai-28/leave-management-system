package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.LeaveModule;
import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.hr.leave.engine.LeaveCalculator;
import com.hrp.hr.leave.engine.LeaveYear;
import com.hrp.hr.leave.service.LeaveValidationService.Evaluation;
import com.hrp.hr.leave.service.LeaveValidationService.Mode;
import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.events.EventPublisher;
import com.hrp.platform.notifications.NotificationService;
import com.hrp.platform.security.AppUser;
import com.hrp.platform.security.AppUserRepository;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import jakarta.persistence.EntityManager;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/** Leave application lifecycle: drafts, submission, approval, rejection and cancellation. */
@Service
public class LeaveRequestService {

    private final LeaveRequestRepository requests;
    private final LeaveTypeRepository types;
    private final ApprovalDecisionRepository decisions;
    private final LeaveDocumentRepository documents;
    private final LeaveBalanceTransactionRepository ledgerRepo;
    private final LeaveValidationService validation;
    private final BalanceLedgerService ledger;
    private final LeaveAccess access;
    private final EmployeeDirectory directory;
    private final CalendarService calendars;
    private final AppUserRepository users;
    private final NotificationService notifications;
    private final EventPublisher events;
    private final AuditService audit;
    private final EntityManager em;
    private final Clock clock;
    private ApprovalRouting routing;

    @org.springframework.beans.factory.annotation.Autowired
    void setRouting(ApprovalRouting routing) { this.routing = routing; }

    public LeaveRequestService(LeaveRequestRepository requests, LeaveTypeRepository types, ApprovalDecisionRepository decisions,
                               LeaveDocumentRepository documents, LeaveBalanceTransactionRepository ledgerRepo,
                               LeaveValidationService validation, BalanceLedgerService ledger, LeaveAccess access,
                               EmployeeDirectory directory, CalendarService calendars, AppUserRepository users,
                               NotificationService notifications, EventPublisher events, AuditService audit,
                               EntityManager em, Clock clock) {
        this.requests = requests;
        this.types = types;
        this.decisions = decisions;
        this.documents = documents;
        this.ledgerRepo = ledgerRepo;
        this.validation = validation;
        this.ledger = ledger;
        this.access = access;
        this.directory = directory;
        this.calendars = calendars;
        this.users = users;
        this.notifications = notifications;
        this.events = events;
        this.audit = audit;
        this.em = em;
        this.clock = clock;
    }

    /** @param hours set for hourly (short) leave on one day; null for day-based leave */
    public record RequestInput(UUID leaveTypeId, LocalDate startDate, LocalDate endDate, DayPortion startPortion,
                               DayPortion endPortion, String reason, BigDecimal hours) {
        public RequestInput(UUID leaveTypeId, LocalDate startDate, LocalDate endDate, DayPortion startPortion,
                            DayPortion endPortion, String reason) {
            this(leaveTypeId, startDate, endDate, startPortion, endPortion, reason, null);
        }
    }

    // ---------------------------------------------------------------- preview

    @Transactional
    public Evaluation preview(CurrentUser user, RequestInput in, UUID existingRequestId) {
        EmployeeRef emp = selfEmployee(user);
        LeaveType type = type(user, in.leaveTypeId());
        boolean docs = existingRequestId != null && documents.countByLeaveRequestId(existingRequestId) > 0;
        return validation.evaluate(user.organizationId(), emp, type, in.startDate(), in.endDate(),
                portion(in.startPortion()), portion(in.endPortion()), in.hours(), existingRequestId, docs, Mode.PREVIEW);
    }

    // ---------------------------------------------------------------- drafts

    @Transactional
    public LeaveRequest saveDraft(CurrentUser user, RequestInput in) {
        EmployeeRef emp = selfEmployee(user);
        LeaveType type = type(user, in.leaveTypeId());
        LeaveCalculator.validatePortions(in.startDate(), in.endDate(), portion(in.startPortion()), portion(in.endPortion()))
                .ifPresent(m -> { throw ApiException.badRequest("INVALID_DATES", m); });
        LeaveRequest r = new LeaveRequest(user.organizationId(), emp.id(), type.getId(), in.startDate(), in.endDate(),
                portion(in.startPortion()), portion(in.endPortion()), clean(in.reason()), null, clock.instant());
        r.setHours(in.hours());
        requests.save(r);
        audit.record(user, "leave.request.draft_saved", "leave_request", r.getId(), Map.of());
        return r;
    }

    @Transactional
    public LeaveRequest updateDraft(CurrentUser user, UUID id, RequestInput in, long version) {
        LeaveRequest r = ownRequest(user, id);
        checkVersion(r, version);
        LeaveType type = type(user, in.leaveTypeId());
        LeaveCalculator.validatePortions(in.startDate(), in.endDate(), portion(in.startPortion()), portion(in.endPortion()))
                .ifPresent(m -> { throw ApiException.badRequest("INVALID_DATES", m); });
        r.updateDraft(type.getId(), in.startDate(), in.endDate(), portion(in.startPortion()), portion(in.endPortion()),
                clean(in.reason()), clock.instant());
        r.setHours(in.hours());
        return requests.save(r);
    }

    // ---------------------------------------------------------------- submit

    /**
     * Submits a new request. A repeated call with the same idempotency key returns the original request
     * instead of creating a duplicate (double-click / network retry protection).
     */
    @Transactional
    public LeaveRequest submit(CurrentUser user, RequestInput in, String idempotencyKey) {
        CurrentUserProvider.require(user, Permissions.LEAVE_SELF);
        EmployeeRef emp = selfEmployee(user);
        String key = normalizeKey(idempotencyKey);
        if (key != null) {
            Optional<LeaveRequest> existing = requests.findByEmployeeIdAndIdempotencyKey(emp.id(), key);
            if (existing.isPresent()) return existing.get();
        }
        ledger.lockEmployee(emp.id());
        if (key != null) {
            Optional<LeaveRequest> existing = requests.findByEmployeeIdAndIdempotencyKey(emp.id(), key);
            if (existing.isPresent()) return existing.get();
        }
        LeaveType type = type(user, in.leaveTypeId());
        LeaveRequest r = new LeaveRequest(user.organizationId(), emp.id(), type.getId(), in.startDate(), in.endDate(),
                portion(in.startPortion()), portion(in.endPortion()), clean(in.reason()), key, clock.instant());
        r.setHours(in.hours());
        return doSubmit(user, emp, type, r, LeaveStatus.DRAFT);
    }

    @Transactional
    public LeaveRequest submitDraft(CurrentUser user, UUID id, long version) {
        CurrentUserProvider.require(user, Permissions.LEAVE_SELF);
        EmployeeRef emp = selfEmployee(user);
        ledger.lockEmployee(emp.id());
        LeaveRequest r = requests.findForUpdate(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Leave request"));
        em.refresh(r);
        if (!r.getEmployeeId().equals(emp.id())) throw ApiException.notFound("Leave request");
        checkVersion(r, version);
        if (r.getStatus() != LeaveStatus.DRAFT) throw ApiException.conflict("NOT_A_DRAFT", "Only drafts can be submitted");
        return doSubmit(user, emp, type(user, r.getLeaveTypeId()), r, LeaveStatus.DRAFT);
    }

    private LeaveRequest doSubmit(CurrentUser user, EmployeeRef emp, LeaveType type, LeaveRequest r, LeaveStatus from) {
        boolean docs = documents.countByLeaveRequestId(r.getId()) > 0;
        Evaluation eval = validation.evaluate(user.organizationId(), emp, type, r.getStartDate(), r.getEndDate(),
                r.getStartPortion(), r.getEndPortion(), r.getHours(), r.getId(), docs, Mode.SUBMIT);
        if (!eval.valid()) throw validationFailed(eval);
        r.setCalculation(eval.policy().getId(), eval.calculation().chargeableDays(), stringKeys(eval.calculation().byYear()));
        r.transitionTo(LeaveStatus.PENDING, clock.instant());
        r.startApproval(ApprovalRouting.encode(routing.resolveChain(user.organizationId(), emp, r.getChargeableDays())));
        requests.save(r);
        if (eval.policy().isReservePending()) {
            for (Map.Entry<Integer, BigDecimal> e : eval.calculation().byYear().entrySet()) {
                LeaveBalance b = ledger.lock(user.organizationId(), emp.id(), type.getId(), e.getKey());
                ledger.post(b, TxType.RESERVATION, e.getValue(), firstChargedDate(eval.calculation(), e.getKey(), calendars.leaveYear(r.getOrganizationId())), r.getId(),
                        "Reserved for pending request", LeaveValidationService.reservationKey(r.getId(), e.getKey()), user.userId());
            }
        }
        decisions.save(new ApprovalDecision(user.organizationId(), r.getId(), user.userId(), from, LeaveStatus.PENDING, null, clock.instant()));
        audit.record(user, "leave.request.submitted", "leave_request", r.getId(),
                Map.of("leaveType", type.getCode(), "chargeableDays", r.getChargeableDays().toPlainString(), "policyVersion", eval.policy().getVersionNo()));
        events.publish("leave.request.submitted", 1, LeaveModule.ID, user.organizationId(), "leave_request", r.getId(), eventPayload(r, type, null));
        notifyCurrentApprovers(user, emp, type, r, LeaveNotificationTemplates.SUBMITTED, "leave-submitted:" + r.getId());
        notifyOversight(user, emp, type, r);
        return r;
    }

    /**
     * Department HR and Super Admins see every new request at once, even while it waits for an earlier
     * step (for example the reporting manager). People already asked to decide are not told twice.
     */
    private void notifyOversight(CurrentUser user, EmployeeRef emp, LeaveType type, LeaveRequest r) {
        Set<UUID> recipients = new LinkedHashSet<>(routing.approversFor(user.organizationId(), emp, ApprovalRouting.Approver.DEPARTMENT_HR));
        recipients.addAll(routing.approversFor(user.organizationId(), emp, ApprovalRouting.Approver.SUPER_ADMIN));
        recipients.removeAll(routing.currentApprovers(r));
        recipients.remove(user.userId());
        String waitingFor = ApprovalRouting.currentStep(r).label;
        for (UUID recipient : recipients) {
            notifications.notify(user.organizationId(), recipient, LeaveNotificationTemplates.SUBMITTED_FYI,
                    Map.of("employee", emp.fullName(), "days", fmt(r.getChargeableDays()), "leaveType", type.getName(),
                            "start", r.getStartDate(), "end", r.getEndDate(), "waitingFor", waitingFor),
                    "/leave/approvals?view=all", "leave-submitted-fyi:" + r.getId() + ":" + recipient);
        }
    }

    /** Tells the current step's approvers (and their delegates) that the request awaits them. */
    private void notifyCurrentApprovers(CurrentUser user, EmployeeRef emp, LeaveType type, LeaveRequest r, String template, String dedupe) {
        List<ApprovalRouting.Approver> chain = ApprovalRouting.chainOf(r);
        for (UUID approver : routing.currentApprovers(r)) {
            notifications.notify(user.organizationId(), approver, template,
                    Map.of("employee", emp.fullName(), "days", fmt(r.getChargeableDays()), "leaveType", type.getName(),
                            "start", r.getStartDate(), "end", r.getEndDate(), "actor", user.displayName(),
                            "step", r.getApprovalStep(), "steps", chain.size()),
                    "/leave/approvals?request=" + r.getId(), dedupe + ":" + approver);
        }
    }

    // ---------------------------------------------------------------- decisions

    @Transactional
    public LeaveRequest approve(CurrentUser user, UUID id, long version, String comment) {
        LeaveRequest r = lockForDecision(user, id, version);
        access.requireDecide(user, r);
        EmployeeRef emp = directory.find(user.organizationId(), r.getEmployeeId()).orElseThrow();
        LeaveType type = type(user, r.getLeaveTypeId());
        boolean docs = documents.countByLeaveRequestId(r.getId()) > 0;
        // Mandatory re-validation at decision time (balances, overlaps, documents, employment, policy).
        Evaluation eval = validation.evaluate(user.organizationId(), emp, type, r.getStartDate(), r.getEndDate(),
                r.getStartPortion(), r.getEndPortion(), r.getHours(), r.getId(), docs, Mode.APPROVAL);
        if (!eval.valid()) throw validationFailed(eval);

        if (!ApprovalRouting.isLastStep(r)) return approveStep(user, emp, type, r, comment);

        Map<String, BigDecimal> previous = new HashMap<>(r.getChargeBreakdown());
        BigDecimal previousTotal = r.getChargeableDays();
        releaseReservations(user, r, previous);
        for (Map.Entry<Integer, BigDecimal> e : eval.calculation().byYear().entrySet()) {
            LeaveBalance b = ledger.lock(user.organizationId(), emp.id(), type.getId(), e.getKey());
            ledger.post(b, TxType.CONSUMPTION, e.getValue(), firstChargedDate(eval.calculation(), e.getKey(), calendars.leaveYear(r.getOrganizationId())), r.getId(),
                    "Approved leave", "CONS:" + r.getId() + ":" + e.getKey(), user.userId());
        }
        String note = clean(comment);
        if (previousTotal.compareTo(eval.calculation().chargeableDays()) != 0) {
            String recalculated = "Chargeable days recalculated from " + fmt(previousTotal) + " to "
                    + fmt(eval.calculation().chargeableDays()) + " due to calendar or policy changes since submission.";
            note = note == null ? recalculated : note + " (" + recalculated + ")";
        }
        r.setCalculation(eval.policy().getId(), eval.calculation().chargeableDays(), stringKeys(eval.calculation().byYear()));
        r.transitionTo(LeaveStatus.APPROVED, clock.instant());
        r.recordDecision(user.userId(), note, clock.instant());
        requests.save(r);
        decisions.save(new ApprovalDecision(user.organizationId(), r.getId(), user.userId(), LeaveStatus.PENDING, LeaveStatus.APPROVED, note, clock.instant()));
        audit.record(user, "leave.request.approved", "leave_request", r.getId(),
                Map.of("chargeableDays", r.getChargeableDays().toPlainString(), "recalculated", previousTotal.compareTo(r.getChargeableDays()) != 0));
        events.publish("leave.request.approved", 1, LeaveModule.ID, user.organizationId(), "leave_request", r.getId(),
                eventPayload(r, type, eval.calculation()));
        notifyEmployee(user, emp, r, LeaveNotificationTemplates.APPROVED, type, Map.of());
        return r;
    }

    /** Approves one step of a multi-level chain: the request stays pending and moves to the next approver. */
    private LeaveRequest approveStep(CurrentUser user, EmployeeRef emp, LeaveType type, LeaveRequest r, String comment) {
        List<ApprovalRouting.Approver> chain = ApprovalRouting.chainOf(r);
        ApprovalRouting.Approver done = ApprovalRouting.currentStep(r);
        int step = r.getApprovalStep();
        r.advanceApproval(clock.instant());
        requests.save(r);
        String note = "Step " + step + " of " + chain.size() + " approved (" + done.label + ")" + (clean(comment) == null ? "" : ": " + clean(comment));
        decisions.save(new ApprovalDecision(user.organizationId(), r.getId(), user.userId(), LeaveStatus.PENDING, LeaveStatus.PENDING, note, clock.instant()));
        audit.record(user, "leave.request.step_approved", "leave_request", r.getId(),
                Map.of("step", step, "of", chain.size(), "approver", done.name()));
        notifyEmployee(user, emp, r, LeaveNotificationTemplates.STEP_APPROVED, type,
                Map.of("next", ApprovalRouting.currentStep(r).label, "step", step, "steps", chain.size()));
        notifyCurrentApprovers(user, emp, type, r, LeaveNotificationTemplates.AWAITING_STEP, "leave-step" + r.getApprovalStep() + ":" + r.getId());
        return r;
    }

    @Transactional
    public LeaveRequest reject(CurrentUser user, UUID id, long version, String reason) {
        String why = clean(reason);
        if (why == null) throw ApiException.badRequest("REASON_REQUIRED", "A reason is required when rejecting a request");
        LeaveRequest r = lockForDecision(user, id, version);
        access.requireDecide(user, r);
        EmployeeRef emp = directory.find(user.organizationId(), r.getEmployeeId()).orElseThrow();
        LeaveType type = type(user, r.getLeaveTypeId());
        releaseReservations(user, r, r.getChargeBreakdown());
        r.transitionTo(LeaveStatus.REJECTED, clock.instant());
        r.recordDecision(user.userId(), why, clock.instant());
        requests.save(r);
        decisions.save(new ApprovalDecision(user.organizationId(), r.getId(), user.userId(), LeaveStatus.PENDING, LeaveStatus.REJECTED, why, clock.instant()));
        audit.record(user, "leave.request.rejected", "leave_request", r.getId(), Map.of());
        events.publish("leave.request.rejected", 1, LeaveModule.ID, user.organizationId(), "leave_request", r.getId(), eventPayload(r, type, null));
        notifyEmployee(user, emp, r, LeaveNotificationTemplates.REJECTED, type, Map.of("reason", why));
        return r;
    }

    /**
     * Cancels a draft, pending or (when policy allows, before it starts) approved request. HR with
     * leave.org.decide may cancel any pending/approved request, for example to correct records.
     */
    @Transactional
    public LeaveRequest cancel(CurrentUser user, UUID id, long version, String reason) {
        LeaveRequest r0 = requests.findByIdAndOrganizationId(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Leave request"));
        access.requireView(user, r0);
        ledger.lockEmployee(r0.getEmployeeId());
        LeaveRequest r = requests.findForUpdate(id, user.organizationId()).orElseThrow();
        em.refresh(r);
        checkVersion(r, version);
        boolean own = r.getEmployeeId().equals(user.employeeId());
        boolean hr = user.has(Permissions.LEAVE_ORG_DECIDE) && !own;
        if (!own && !hr) throw ApiException.forbidden("You cannot cancel this request");
        LeaveType type = type(user, r.getLeaveTypeId());
        LeaveStatus from = r.getStatus();
        if (from == LeaveStatus.APPROVED && own && !user.has(Permissions.LEAVE_ORG_DECIDE)) {
            LeavePolicy policy = r.getPolicyId() == null ? null : em.find(LeavePolicy.class, r.getPolicyId());
            if (policy != null && !policy.isAllowCancelAfterApproval()) {
                throw ApiException.unprocessable("CANCELLATION_NOT_ALLOWED", "Policy does not allow cancelling approved " + type.getName() + "; contact HR");
            }
            if (!r.getStartDate().isAfter(calendars.today(user.organizationId()))) {
                throw ApiException.unprocessable("CANCELLATION_NOT_ALLOWED", "Approved leave that has already started cannot be cancelled; contact HR");
            }
        }
        r.transitionTo(LeaveStatus.CANCELLED, clock.instant());
        if (from == LeaveStatus.PENDING) {
            releaseReservations(user, r, r.getChargeBreakdown());
        } else if (from == LeaveStatus.APPROVED) {
            for (Map.Entry<String, BigDecimal> e : r.getChargeBreakdown().entrySet()) {
                int year = Integer.parseInt(e.getKey());
                if (!ledger.hasPosting("CONS:" + r.getId() + ":" + year)) continue;
                LeaveBalance b = ledger.lock(user.organizationId(), r.getEmployeeId(), r.getLeaveTypeId(), year);
                BigDecimal consumed = ledgerRepo.findByLeaveRequestIdOrderByCreatedAtAsc(r.getId()).stream()
                        .filter(t -> t.getType() == TxType.CONSUMPTION && t.getBalanceId().equals(b.getId()))
                        .map(LeaveBalanceTransaction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
                ledger.post(b, TxType.CONSUMPTION_REVERSAL, consumed.negate(), LocalDate.now(clock), r.getId(),
                        "Approved leave cancelled", "CONSREV:" + r.getId() + ":" + year, user.userId());
            }
        }
        String why = clean(reason);
        r.recordCancellation(user.userId(), why, clock.instant());
        requests.save(r);
        decisions.save(new ApprovalDecision(user.organizationId(), r.getId(), user.userId(), from, LeaveStatus.CANCELLED, why, clock.instant()));
        audit.record(user, "leave.request.cancelled", "leave_request", r.getId(), Map.of("fromStatus", from.name(), "byHr", hr));
        if (from != LeaveStatus.DRAFT) {
            events.publish("leave.request.cancelled", 1, LeaveModule.ID, user.organizationId(), "leave_request", r.getId(),
                    eventPayload(r, type, null, from));
            EmployeeRef emp = directory.find(user.organizationId(), r.getEmployeeId()).orElseThrow();
            Set<UUID> recipients = new HashSet<>(from == LeaveStatus.PENDING ? routing.stepApprovers(r) : approverUserIds(user.organizationId(), emp));
            if (emp.userId() != null) recipients.add(emp.userId());
            recipients.remove(user.userId());
            for (UUID recipient : recipients) {
                notifications.notify(user.organizationId(), recipient, LeaveNotificationTemplates.CANCELLED,
                        Map.of("leaveType", type.getName(), "employee", emp.fullName(), "start", r.getStartDate(), "end", r.getEndDate(),
                                "actor", user.displayName()),
                        "/leave/requests/" + r.getId(), "leave-cancelled:" + r.getId() + ":" + recipient);
            }
        }
        return r;
    }

    // ---------------------------------------------------------------- queries

    @Transactional(readOnly = true)
    public LeaveRequest get(CurrentUser user, UUID id) {
        LeaveRequest r = requests.findByIdAndOrganizationId(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Leave request"));
        access.requireView(user, r);
        return r;
    }

    @Transactional(readOnly = true)
    public List<ApprovalDecision> history(CurrentUser user, UUID id) {
        get(user, id);
        return decisions.findByLeaveRequestIdOrderByCreatedAtAsc(id);
    }

    /** Pending requests the user is authorized to decide, oldest first. */
    @Transactional(readOnly = true)
    public List<LeaveRequest> pendingForApprover(CurrentUser user) {
        return requests.findByOrganizationIdAndStatusOrderBySubmittedAtAsc(user.organizationId(), LeaveStatus.PENDING).stream()
                .filter(r -> access.decisionBlock(user, r) == LeaveAccess.DecisionBlock.NONE)
                .toList();
    }

    // ---------------------------------------------------------------- helpers

    private LeaveRequest lockForDecision(CurrentUser user, UUID id, long version) {
        LeaveRequest r0 = requests.findByIdAndOrganizationId(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Leave request"));
        access.requireView(user, r0);
        ledger.lockEmployee(r0.getEmployeeId());
        LeaveRequest r = requests.findForUpdate(id, user.organizationId()).orElseThrow();
        em.refresh(r);
        if (r.getStatus() != LeaveStatus.PENDING) {
            throw ApiException.conflict("ALREADY_DECIDED", "This request has already been " + r.getStatus().name().toLowerCase() + ". Refresh to see the latest state.");
        }
        checkVersion(r, version);
        return r;
    }

    private void releaseReservations(CurrentUser user, LeaveRequest r, Map<String, BigDecimal> breakdown) {
        for (Map.Entry<String, BigDecimal> e : breakdown.entrySet()) {
            int year = Integer.parseInt(e.getKey());
            if (!ledger.hasPosting(LeaveValidationService.reservationKey(r.getId(), year))) continue;
            LeaveBalance b = ledger.lock(user.organizationId(), r.getEmployeeId(), r.getLeaveTypeId(), year);
            BigDecimal reserved = ledgerRepo.findByLeaveRequestIdOrderByCreatedAtAsc(r.getId()).stream()
                    .filter(t -> t.getType() == TxType.RESERVATION && t.getBalanceId().equals(b.getId()))
                    .map(LeaveBalanceTransaction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            ledger.post(b, TxType.RESERVATION_RELEASE, reserved.negate(), LocalDate.now(clock), r.getId(),
                    "Reservation released", LeaveValidationService.releaseKey(r.getId(), year), user.userId());
        }
    }

    /**
     * Approver user accounts: the HR appointed to the employee's department; Super Admins for requests
     * from HR staff, or when the department has no HR.
     */
    List<UUID> approverUserIds(UUID orgId, EmployeeRef emp) {
        return List.copyOf(routing.approversFor(orgId, emp, ApprovalRouting.Approver.DEPARTMENT_HR));
    }

    private void notifyEmployee(CurrentUser actor, EmployeeRef emp, LeaveRequest r, String template, LeaveType type, Map<String, Object> extra) {
        if (emp.userId() == null) return;
        Map<String, Object> params = new HashMap<>(extra);
        params.put("leaveType", type.getName());
        params.put("start", r.getStartDate());
        params.put("end", r.getEndDate());
        params.put("days", fmt(r.getChargeableDays()));
        params.put("actor", actor.displayName());
        notifications.notify(actor.organizationId(), emp.userId(), template, params, "/leave/requests/" + r.getId(),
                template + ":" + r.getId() + (LeaveNotificationTemplates.STEP_APPROVED.equals(template) ? ":" + r.getApprovalStep() : ""));
    }

    private Map<String, Object> eventPayload(LeaveRequest r, LeaveType type, LeaveCalculator.Calculation calc) {
        return eventPayload(r, type, calc, null);
    }

    /** Event payloads carry no reasons, comments or documents; medical leave types are reported as PROTECTED. */
    private Map<String, Object> eventPayload(LeaveRequest r, LeaveType type, LeaveCalculator.Calculation calc, LeaveStatus previousStatus) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("requestId", r.getId().toString());
        p.put("employeeId", r.getEmployeeId().toString());
        p.put("category", type.isMedical() ? "PROTECTED" : "STANDARD");
        if (!type.isMedical()) p.put("leaveTypeCode", type.getCode());
        p.put("startDate", r.getStartDate().toString());
        p.put("endDate", r.getEndDate().toString());
        p.put("startPortion", r.getStartPortion().name());
        p.put("endPortion", r.getEndPortion().name());
        p.put("chargeableDays", r.getChargeableDays().toPlainString());
        p.put("status", r.getStatus().name());
        if (previousStatus != null) p.put("previousStatus", previousStatus.name());
        if (calc != null) {
            List<Map<String, String>> days = new ArrayList<>();
            for (LeaveCalculator.DayCharge d : calc.days()) {
                if (d.charged().signum() == 0) continue;
                days.add(Map.of("date", d.date().toString(),
                        "portion", d.firstHalf() && d.secondHalf() ? "FULL" : d.firstHalf() ? "FIRST_HALF" : "SECOND_HALF"));
            }
            p.put("absenceDays", days);
        }
        return p;
    }

    private EmployeeRef selfEmployee(CurrentUser user) {
        if (user.employeeId() == null) throw ApiException.forbidden("No employee profile is linked to your account");
        return directory.find(user.organizationId(), user.employeeId()).orElseThrow(() -> ApiException.notFound("Employee profile"));
    }

    private LeaveRequest ownRequest(CurrentUser user, UUID id) {
        LeaveRequest r = requests.findByIdAndOrganizationId(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Leave request"));
        if (!r.getEmployeeId().equals(user.employeeId())) throw ApiException.notFound("Leave request");
        return r;
    }

    LeaveType type(CurrentUser user, UUID leaveTypeId) {
        if (leaveTypeId == null) throw ApiException.badRequest("LEAVE_TYPE_REQUIRED", "Leave type is required");
        return types.findByIdAndOrganizationId(leaveTypeId, user.organizationId()).orElseThrow(() -> ApiException.badRequest("INVALID_LEAVE_TYPE", "Unknown leave type"));
    }

    private static void checkVersion(LeaveRequest r, long version) {
        if (r.getVersion() != version) {
            throw ApiException.conflict("STALE_DATA", "This request changed since you loaded it. Refresh to see the latest version.");
        }
    }

    private static ApiException validationFailed(Evaluation eval) {
        List<Map<String, String>> checks = eval.checks().stream()
                .map(c -> Map.of("code", c.code(), "status", c.status().name(), "message", c.message())).toList();
        String first = eval.failures().isEmpty() ? "Validation failed" : eval.failures().get(0).message();
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "POLICY_VALIDATION_FAILED", first, List.of(), Map.of("checks", checks));
    }

    private static LocalDate firstChargedDate(LeaveCalculator.Calculation calc, int year, LeaveYear ly) {
        return calc.days().stream().filter(d -> ly.of(d.date()) == year && d.charged().signum() > 0)
                .map(LeaveCalculator.DayCharge::date).findFirst().orElse(ly.start(year));
    }

    private static Map<String, BigDecimal> stringKeys(Map<Integer, BigDecimal> m) {
        Map<String, BigDecimal> out = new TreeMap<>();
        m.forEach((k, v) -> out.put(String.valueOf(k), v));
        return out;
    }

    private static DayPortion portion(DayPortion p) {
        return p == null ? DayPortion.FULL : p;
    }

    private static String normalizeKey(String key) {
        if (key == null || key.isBlank()) return null;
        String k = key.trim();
        if (k.length() > 100 || !k.matches("^[A-Za-z0-9-_:.]+$")) throw ApiException.badRequest("INVALID_IDEMPOTENCY_KEY", "Idempotency-Key is invalid");
        return k;
    }

    static String clean(String s) {
        if (s == null) return null;
        String t = s.strip();
        if (t.isEmpty()) return null;
        return t.length() > 1000 ? t.substring(0, 1000) : t;
    }

    static String fmt(BigDecimal v) {
        return v == null ? "0" : v.stripTrailingZeros().toPlainString();
    }

    Instant now() {
        return clock.instant();
    }
}
