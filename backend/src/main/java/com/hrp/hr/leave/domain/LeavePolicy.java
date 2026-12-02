package com.hrp.hr.leave.domain;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A versioned, effective-dated rule set for one leave type. Rows are immutable once created;
 * a rule change is a new version, and the previous open-ended version is closed the day before.
 */
@Entity
@Table(name = "leave_policy")
public class LeavePolicy {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "leave_type_id", nullable = false)
    private UUID leaveTypeId;

    @Column(name = "version_no", nullable = false)
    private int versionNo;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    @Column(name = "annual_allocation", nullable = false)
    private BigDecimal annualAllocation;

    @Enumerated(EnumType.STRING)
    @Column(name = "accrual_method", nullable = false)
    private AccrualMethod accrualMethod;

    @Column(name = "prorate_on_join", nullable = false)
    private boolean prorateOnJoin;

    @Column(name = "carry_forward_max", nullable = false)
    private BigDecimal carryForwardMax;

    @Column(name = "carry_forward_expiry_months")
    private Integer carryForwardExpiryMonths;

    @Column(name = "reserve_pending", nullable = false)
    private boolean reservePending;

    @Column(name = "allow_negative", nullable = false)
    private boolean allowNegative;

    @Column(name = "max_consecutive_days")
    private BigDecimal maxConsecutiveDays;

    @Column(name = "min_notice_days", nullable = false)
    private int minNoticeDays;

    @Column(name = "document_required_after_days")
    private BigDecimal documentRequiredAfterDays;

    @Column(name = "allow_cancel_after_approval", nullable = false)
    private boolean allowCancelAfterApproval;

    @Column(name = "count_non_working_days", nullable = false)
    private boolean countNonWorkingDays;

    @Column(name = "allow_backdated", nullable = false)
    private boolean allowBackdated;

    private String notes;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "created_by")
    private UUID createdBy;

    protected LeavePolicy() {}

    public LeavePolicy(UUID organizationId, UUID leaveTypeId, int versionNo, LocalDate effectiveFrom, Rules rules, UUID createdBy) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.leaveTypeId = leaveTypeId;
        this.versionNo = versionNo;
        this.effectiveFrom = effectiveFrom;
        this.annualAllocation = rules.annualAllocation();
        this.accrualMethod = rules.accrualMethod();
        this.prorateOnJoin = rules.prorateOnJoin();
        this.carryForwardMax = rules.carryForwardMax();
        this.carryForwardExpiryMonths = rules.carryForwardExpiryMonths();
        this.reservePending = rules.reservePending();
        this.allowNegative = rules.allowNegative();
        this.maxConsecutiveDays = rules.maxConsecutiveDays();
        this.minNoticeDays = rules.minNoticeDays();
        this.documentRequiredAfterDays = rules.documentRequiredAfterDays();
        this.allowCancelAfterApproval = rules.allowCancelAfterApproval();
        this.countNonWorkingDays = rules.countNonWorkingDays();
        this.allowBackdated = rules.allowBackdated();
        this.notes = rules.notes();
        this.createdBy = createdBy;
    }

    /** Value object describing a policy's configurable rules. */
    public record Rules(BigDecimal annualAllocation, AccrualMethod accrualMethod, boolean prorateOnJoin,
                        BigDecimal carryForwardMax, Integer carryForwardExpiryMonths, boolean reservePending,
                        boolean allowNegative, BigDecimal maxConsecutiveDays, int minNoticeDays,
                        BigDecimal documentRequiredAfterDays, boolean allowCancelAfterApproval,
                        boolean countNonWorkingDays, boolean allowBackdated, String notes) {}

    public Rules rules() {
        return new Rules(annualAllocation, accrualMethod, prorateOnJoin, carryForwardMax, carryForwardExpiryMonths, reservePending,
                allowNegative, maxConsecutiveDays, minNoticeDays, documentRequiredAfterDays, allowCancelAfterApproval,
                countNonWorkingDays, allowBackdated, notes);
    }

    public boolean effectiveOn(LocalDate date) {
        return !date.isBefore(effectiveFrom) && (effectiveTo == null || !date.isAfter(effectiveTo));
    }

    public void closeOn(LocalDate lastDay) {
        this.effectiveTo = lastDay;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getLeaveTypeId() { return leaveTypeId; }
    public int getVersionNo() { return versionNo; }
    public LocalDate getEffectiveFrom() { return effectiveFrom; }
    public LocalDate getEffectiveTo() { return effectiveTo; }
    public BigDecimal getAnnualAllocation() { return annualAllocation; }
    public AccrualMethod getAccrualMethod() { return accrualMethod; }
    public boolean isProrateOnJoin() { return prorateOnJoin; }
    public BigDecimal getCarryForwardMax() { return carryForwardMax; }
    public Integer getCarryForwardExpiryMonths() { return carryForwardExpiryMonths; }
    public boolean isReservePending() { return reservePending; }
    public boolean isAllowNegative() { return allowNegative; }
    public BigDecimal getMaxConsecutiveDays() { return maxConsecutiveDays; }
    public int getMinNoticeDays() { return minNoticeDays; }
    public BigDecimal getDocumentRequiredAfterDays() { return documentRequiredAfterDays; }
    public boolean isAllowCancelAfterApproval() { return allowCancelAfterApproval; }
    public boolean isCountNonWorkingDays() { return countNonWorkingDays; }
    public boolean isAllowBackdated() { return allowBackdated; }
    public String getNotes() { return notes; }
    public Instant getCreatedAt() { return createdAt; }
}
