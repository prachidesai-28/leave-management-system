package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.domain.*;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.Permissions;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/**
 * Deterministic review packet for an approver: dates, chargeable days, policy checks, authoritative
 * balances, staffing impact, missing information and limited history. The AI approval assistant only
 * narrates this packet; it never decides.
 */
@Service
public class LeaveReviewService {

    private final LeaveRequestRepository requests;
    private final LeaveTypeRepository types;
    private final LeaveDocumentRepository documents;
    private final LeaveValidationService validation;
    private final StaffingConflictService staffing;
    private final AbsenceIndex absences;
    private final LeaveAccess access;
    private final EmployeeDirectory directory;
    private final com.hrp.hr.leave.engine.CalendarService calendars;

    public LeaveReviewService(LeaveRequestRepository requests, LeaveTypeRepository types, LeaveDocumentRepository documents,
                              LeaveValidationService validation, StaffingConflictService staffing, AbsenceIndex absences,
                              LeaveAccess access, EmployeeDirectory directory, com.hrp.hr.leave.engine.CalendarService calendars) {
        this.calendars = calendars;
        this.requests = requests;
        this.types = types;
        this.documents = documents;
        this.validation = validation;
        this.staffing = staffing;
        this.absences = absences;
        this.access = access;
        this.directory = directory;
    }

    public record Review(UUID requestId, String employee, String department, String leaveType, boolean medical,
                         LocalDate startDate, LocalDate endDate, String portions, BigDecimal chargeableDays,
                         String status, boolean canDecide, List<LeaveValidationService.PolicyCheck> checks,
                         List<LeaveValidationService.YearBalance> balances, List<StaffingConflictService.GroupDay> staffing,
                         List<String> missingInformation, Map<String, BigDecimal> approvedDaysThisYear,
                         int otherPendingRequests, Integer policyVersion, String outcome) {}

    @Transactional
    public Review review(CurrentUser user, UUID requestId) {
        LeaveRequest r = requests.findByIdAndOrganizationId(requestId, user.organizationId()).orElseThrow(() -> ApiException.notFound("Leave request"));
        access.requireView(user, r);
        boolean canDecide = access.decisionBlock(user, r) == LeaveAccess.DecisionBlock.NONE;
        if (!canDecide && !user.hasAny(Permissions.LEAVE_TEAM_READ, Permissions.LEAVE_ORG_READ)) {
            throw ApiException.forbidden("Review summaries are available to approvers");
        }
        LeaveType type = types.findById(r.getLeaveTypeId()).orElseThrow();
        EmployeeRef emp = directory.find(user.organizationId(), r.getEmployeeId()).orElseThrow();
        boolean docs = documents.countByLeaveRequestId(r.getId()) > 0;
        LeaveValidationService.Evaluation eval = validation.evaluate(user.organizationId(), emp, type, r.getStartDate(), r.getEndDate(),
                r.getStartPortion(), r.getEndPortion(), r.getHours(), r.getId(), docs, LeaveValidationService.Mode.APPROVAL);

        List<String> missing = new ArrayList<>();
        if (eval.documentRequired() && !docs) missing.add("Required supporting document has not been attached");
        if (r.getReason() == null && !type.isMedical()) missing.add("No reason was provided (optional under current policy)");
        if (emp.managerId() == null) missing.add("Employee has no assigned manager");

        com.hrp.hr.leave.engine.LeaveYear ly = calendars.leaveYear(user.organizationId());
        int year = ly.of(r.getStartDate());
        Map<String, BigDecimal> history = new LinkedHashMap<>();
        AbsenceIndex.Snapshot snap = absences.load(user.organizationId(), Optional.of(Set.of(emp.id())), List.of(LeaveStatus.APPROVED),
                ly.start(year), ly.end(year), null, null);
        boolean medicalVisible = user.has(Permissions.LEAVE_MEDICAL_READ);
        for (AbsenceIndex.AbsenceDay d : snap.days()) {
            if (d.type().isMedical() && !medicalVisible) continue;
            history.merge(d.type().getCode(), d.amount(), BigDecimal::add);
        }
        int otherPending = (int) requests.findOverlapping(emp.id(), LocalDate.of(2000, 1, 1), LocalDate.of(2100, 1, 1), List.of(LeaveStatus.PENDING))
                .stream().filter(o -> !o.getId().equals(r.getId())).count();

        String outcome = eval.valid() ? "All configured checks passed" : eval.failures().size() + " blocking check(s) failed";
        String portions = r.getStartDate().equals(r.getEndDate()) ? r.getStartPortion().name() : r.getStartPortion() + " to " + r.getEndPortion();
        return new Review(r.getId(), emp.fullName(), emp.departmentName(), type.getCode() + " - " + type.getName(), type.isMedical(),
                r.getStartDate(), r.getEndDate(), portions, eval.calculation() == null ? r.getChargeableDays() : eval.calculation().chargeableDays(),
                r.getStatus().name(), canDecide, eval.checks(), eval.balances(),
                r.getStatus() == LeaveStatus.PENDING ? staffing.impactOf(user, r) : List.of(), missing, history, otherPending,
                eval.policy() == null ? null : eval.policy().getVersionNo(), outcome);
    }
}
