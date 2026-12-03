package com.hrp.hr.leave.web;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.service.ApprovalRouting;
import com.hrp.hr.leave.service.LeaveAccess;
import com.hrp.hr.leave.service.LeaveValidationService;
import com.hrp.platform.security.AppUser;
import com.hrp.platform.security.AppUserRepository;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.Permissions;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/** Maps leave entities to API DTOs, applying field-level privacy (medical reasons, drafts). */
@Component
public class LeaveViews {

    private final EmployeeDirectory directory;
    private final LeaveTypeRepository types;
    private final LeaveDocumentRepository documents;
    private final AppUserRepository users;
    private final LeaveAccess access;

    public LeaveViews(EmployeeDirectory directory, LeaveTypeRepository types, LeaveDocumentRepository documents,
                      AppUserRepository users, LeaveAccess access) {
        this.directory = directory;
        this.types = types;
        this.documents = documents;
        this.users = users;
        this.access = access;
    }

    public record EmployeeSummary(UUID id, String name, String employeeCode, UUID departmentId, String departmentName, String managerName) {}

    public record TypeSummary(UUID id, String code, String name, String color, boolean medical) {}

    public record RequestView(UUID id, EmployeeSummary employee, TypeSummary leaveType, LocalDate startDate, LocalDate endDate,
                              DayPortion startPortion, DayPortion endPortion, BigDecimal chargeableDays,
                              Map<String, BigDecimal> chargeBreakdown, LeaveStatus status, String reason, boolean reasonRestricted,
                              Instant submittedAt, Instant decidedAt, String decidedBy, String decisionComment,
                              Instant cancelledAt, String cancelledBy, String cancellationReason, Instant createdAt,
                              int documentCount, List<String> allowedActions, long version, UUID combinedGroupId,
                              List<ApprovalStepView> approvalSteps, int approvalStep, BigDecimal hours) {}

    /** One step of the request's approval chain. */
    public record ApprovalStepView(String approver, String label) {}

    public record DecisionView(UUID id, String actor, String fromStatus, String toStatus, String comment, Instant at) {}

    public record CheckView(String code, String status, String message) {}

    public record EvaluationView(BigDecimal chargeableDays, Map<Integer, BigDecimal> byYear, int calendarDays,
                                 int nonWorkingDaysExcluded, List<String> holidaysExcluded, List<CheckView> checks,
                                 List<LeaveValidationService.YearBalance> balances, boolean valid, boolean documentRequired,
                                 Integer policyVersion, LocalDate policyEffectiveFrom) {}

    public EvaluationView evaluation(LeaveValidationService.Evaluation e) {
        List<CheckView> checks = e.checks().stream().map(c -> new CheckView(c.code(), c.status().name(), c.message())).toList();
        if (e.calculation() == null) {
            return new EvaluationView(BigDecimal.ZERO, Map.of(), 0, 0, List.of(), checks, List.of(), false, false, null, null);
        }
        return new EvaluationView(e.calculation().chargeableDays(), e.calculation().byYear(), e.calculation().calendarDays(),
                e.calculation().nonWorkingDaysExcluded(), e.calculation().holidaysExcluded(), checks, e.balances(), e.valid(),
                e.documentRequired(), e.policy() == null ? null : e.policy().getVersionNo(),
                e.policy() == null ? null : e.policy().getEffectiveFrom());
    }

    public RequestView request(CurrentUser user, LeaveRequest r) {
        return requests(user, List.of(r)).get(0);
    }

    public List<RequestView> requests(CurrentUser user, List<LeaveRequest> list) {
        if (list.isEmpty()) return List.of();
        UUID org = user.organizationId();
        Map<UUID, EmployeeRef> emps = directory.byIds(org, list.stream().map(LeaveRequest::getEmployeeId).collect(Collectors.toSet()));
        Map<UUID, LeaveType> typeMap = types.findByOrganizationIdOrderByCode(org).stream().collect(Collectors.toMap(LeaveType::getId, t -> t));
        Set<UUID> userIds = new HashSet<>();
        list.forEach(r -> { if (r.getDecidedBy() != null) userIds.add(r.getDecidedBy()); if (r.getCancelledBy() != null) userIds.add(r.getCancelledBy()); });
        Map<UUID, String> names = users.findAllById(userIds).stream().collect(Collectors.toMap(AppUser::getId, AppUser::getDisplayName));
        Set<UUID> withDocs = new HashSet<>(documents.requestsWithDocuments(list.stream().map(LeaveRequest::getId).toList()));
        List<RequestView> out = new ArrayList<>();
        for (LeaveRequest r : list) {
            EmployeeRef e = emps.get(r.getEmployeeId());
            LeaveType t = typeMap.get(r.getLeaveTypeId());
            boolean sensitive = access.canSeeSensitive(user, r, t);
            out.add(new RequestView(r.getId(),
                    e == null ? null : new EmployeeSummary(e.id(), e.fullName(), e.employeeCode(), e.departmentId(), e.departmentName(), e.managerName()),
                    new TypeSummary(t.getId(), t.getCode(), t.getName(), t.getColor(), t.isMedical()),
                    r.getStartDate(), r.getEndDate(), r.getStartPortion(), r.getEndPortion(), r.getChargeableDays(), r.getChargeBreakdown(),
                    r.getStatus(), sensitive ? r.getReason() : null, !sensitive && r.getReason() != null,
                    r.getSubmittedAt(), r.getDecidedAt(), names.get(r.getDecidedBy()), r.getDecisionComment(),
                    r.getCancelledAt(), names.get(r.getCancelledBy()), r.getCancellationReason(), r.getCreatedAt(),
                    withDocs.contains(r.getId()) ? (int) documents.countByLeaveRequestId(r.getId()) : 0,
                    actions(user, r), r.getVersion(), r.getCombinedGroupId(),
                    ApprovalRouting.chainOf(r).stream().map(a -> new ApprovalStepView(a.name(), a.label)).toList(), r.getApprovalStep(),
                    r.getHours()));
        }
        return out;
    }

    public List<DecisionView> decisions(List<ApprovalDecision> list) {
        Map<UUID, String> names = users.findAllById(list.stream().map(ApprovalDecision::getActorUserId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(AppUser::getId, AppUser::getDisplayName));
        return list.stream().map(d -> new DecisionView(d.getId(), names.getOrDefault(d.getActorUserId(), "System"),
                d.getFromStatus(), d.getToStatus(), d.getComment(), d.getCreatedAt())).toList();
    }

    /** Actions the UI may offer. The backend re-checks every one when it is invoked. */
    List<String> actions(CurrentUser user, LeaveRequest r) {
        List<String> a = new ArrayList<>();
        boolean own = r.getEmployeeId().equals(user.employeeId());
        if (own && r.getStatus() == LeaveStatus.DRAFT) { a.add("EDIT"); a.add("SUBMIT"); a.add("DISCARD"); }
        if (own && (r.getStatus() == LeaveStatus.PENDING || r.getStatus() == LeaveStatus.APPROVED)) a.add("CANCEL");
        if (!own && user.has(Permissions.LEAVE_ORG_DECIDE) && (r.getStatus() == LeaveStatus.PENDING || r.getStatus() == LeaveStatus.APPROVED)) a.add("CANCEL");
        if (own && r.getStatus() != LeaveStatus.REJECTED && r.getStatus() != LeaveStatus.CANCELLED) a.add("UPLOAD_DOCUMENT");
        if (access.decisionBlock(user, r) == LeaveAccess.DecisionBlock.NONE) { a.add("APPROVE"); a.add("REJECT"); }
        return a;
    }
}
