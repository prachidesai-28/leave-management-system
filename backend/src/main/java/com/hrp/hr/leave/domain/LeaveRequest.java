package com.hrp.hr.leave.domain;

import com.hrp.platform.common.ApiException;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "leave_request")
public class LeaveRequest {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "employee_id", nullable = false)
    private UUID employeeId;

    @Column(name = "leave_type_id", nullable = false)
    private UUID leaveTypeId;

    @Column(name = "policy_id")
    private UUID policyId;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "start_portion", nullable = false)
    private DayPortion startPortion;

    @Enumerated(EnumType.STRING)
    @Column(name = "end_portion", nullable = false)
    private DayPortion endPortion;

    @Column(name = "chargeable_days", nullable = false)
    private BigDecimal chargeableDays;

    /** Chargeable days per leave year, e.g. {"2026": 2.0, "2027": 1.5}. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "charge_breakdown", nullable = false)
    private Map<String, BigDecimal> chargeBreakdown = new HashMap<>();

    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private LeaveStatus status;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Column(name = "decision_comment")
    private String decisionComment;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancelled_by")
    private UUID cancelledBy;

    @Column(name = "cancellation_reason")
    private String cancellationReason;

    @Column(name = "idempotency_key")
    private String idempotencyKey;

    @Column(name = "combined_group_id")
    private UUID combinedGroupId;

    /** Comma-separated approver steps fixed at submission (null = department HR only). */
    @Column(name = "approval_chain")
    private String approvalChain;

    /** 1-based index of the step now waiting for a decision. */
    @Column(name = "approval_step", nullable = false)
    private int approvalStep = 1;

    /** Hours taken for an hourly (short) leave on a single day; null for day-based leave. */
    private BigDecimal hours;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected LeaveRequest() {}

    public LeaveRequest(UUID organizationId, UUID employeeId, UUID leaveTypeId, LocalDate startDate, LocalDate endDate,
                        DayPortion startPortion, DayPortion endPortion, String reason, String idempotencyKey, Instant now) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.employeeId = employeeId;
        this.leaveTypeId = leaveTypeId;
        this.startDate = startDate;
        this.endDate = endDate;
        this.startPortion = startPortion;
        this.endPortion = endPortion;
        this.reason = reason;
        this.idempotencyKey = idempotencyKey;
        this.status = LeaveStatus.DRAFT;
        this.chargeableDays = BigDecimal.ZERO;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** Guards every status change against the workflow's transition table. */
    public void transitionTo(LeaveStatus target, Instant now) {
        if (!status.canTransitionTo(target)) {
            throw ApiException.conflict("INVALID_TRANSITION", "A " + status.name().toLowerCase() + " request cannot become " + target.name().toLowerCase());
        }
        this.status = target;
        this.updatedAt = now;
        if (target == LeaveStatus.PENDING) this.submittedAt = now;
    }

    public void recordDecision(UUID actor, String comment, Instant now) {
        this.decidedBy = actor;
        this.decidedAt = now;
        this.decisionComment = comment;
    }

    public void recordCancellation(UUID actor, String reason, Instant now) {
        this.cancelledBy = actor;
        this.cancelledAt = now;
        this.cancellationReason = reason;
    }

    public BigDecimal getHours() { return hours; }

    public void setHours(BigDecimal hours) {
        if (status != LeaveStatus.DRAFT) throw ApiException.conflict("NOT_A_DRAFT", "Only drafts can be edited");
        this.hours = hours;
    }

    public void updateDraft(UUID leaveTypeId, LocalDate start, LocalDate end, DayPortion sp, DayPortion ep, String reason, Instant now) {
        if (status != LeaveStatus.DRAFT) throw ApiException.conflict("NOT_A_DRAFT", "Only drafts can be edited");
        this.leaveTypeId = leaveTypeId;
        this.startDate = start;
        this.endDate = end;
        this.startPortion = sp;
        this.endPortion = ep;
        this.reason = reason;
        this.updatedAt = now;
    }

    public void setCalculation(UUID policyId, BigDecimal chargeable, Map<String, BigDecimal> breakdown) {
        this.policyId = policyId;
        this.chargeableDays = chargeable;
        this.chargeBreakdown = new HashMap<>(breakdown);
    }

    public UUID getId() { return id; }
    public UUID getCombinedGroupId() { return combinedGroupId; }
    public String getApprovalChain() { return approvalChain; }
    public int getApprovalStep() { return approvalStep; }

    /** Fixes the approval chain when the request is submitted and starts at its first step. */
    public void startApproval(String chain) {
        this.approvalChain = chain;
        this.approvalStep = 1;
    }

    /** Moves a pending request on to the next approval step. */
    public void advanceApproval(Instant now) {
        if (status != LeaveStatus.PENDING) throw ApiException.conflict("INVALID_TRANSITION", "Only pending requests move between approval steps");
        this.approvalStep++;
        this.updatedAt = now;
    }
    public void setCombinedGroupId(UUID combinedGroupId) { this.combinedGroupId = combinedGroupId; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getEmployeeId() { return employeeId; }
    public UUID getLeaveTypeId() { return leaveTypeId; }
    public UUID getPolicyId() { return policyId; }
    public LocalDate getStartDate() { return startDate; }
    public LocalDate getEndDate() { return endDate; }
    public DayPortion getStartPortion() { return startPortion; }
    public DayPortion getEndPortion() { return endPortion; }
    public BigDecimal getChargeableDays() { return chargeableDays; }
    public Map<String, BigDecimal> getChargeBreakdown() { return chargeBreakdown; }
    public String getReason() { return reason; }
    public LeaveStatus getStatus() { return status; }
    public Instant getSubmittedAt() { return submittedAt; }
    public Instant getDecidedAt() { return decidedAt; }
    public UUID getDecidedBy() { return decidedBy; }
    public String getDecisionComment() { return decisionComment; }
    public Instant getCancelledAt() { return cancelledAt; }
    public UUID getCancelledBy() { return cancelledBy; }
    public String getCancellationReason() { return cancellationReason; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getVersion() { return version; }
}
