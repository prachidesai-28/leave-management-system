package com.hrp.hr.leave.domain;

import com.hrp.platform.common.ApiException;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** An employee's request to convert unused leave days into pay. HR approval debits the balance. */
@Entity
@Table(name = "encashment_request")
public class EncashmentRequest {

    public enum Status { PENDING, APPROVED, REJECTED, CANCELLED }

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "employee_id", nullable = false)
    private UUID employeeId;

    @Column(name = "leave_type_id", nullable = false)
    private UUID leaveTypeId;

    @Column(name = "leave_year", nullable = false)
    private int leaveYear;

    @Column(nullable = false)
    private BigDecimal days;

    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PENDING;

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decision_comment")
    private String decisionComment;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Version
    private long version;

    protected EncashmentRequest() {}

    public EncashmentRequest(UUID organizationId, UUID employeeId, UUID leaveTypeId, int leaveYear, BigDecimal days, String reason, Instant now) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.employeeId = employeeId;
        this.leaveTypeId = leaveTypeId;
        this.leaveYear = leaveYear;
        this.days = days;
        this.reason = reason;
        this.createdAt = now;
    }

    public void decide(boolean approve, UUID actor, String comment, Instant now) {
        if (status != Status.PENDING) throw ApiException.conflict("NOT_PENDING", "This encashment request has already been decided");
        this.status = approve ? Status.APPROVED : Status.REJECTED;
        this.decidedBy = actor;
        this.decidedAt = now;
        this.decisionComment = comment;
    }

    public void cancel(Instant now) {
        if (status != Status.PENDING) throw ApiException.conflict("NOT_PENDING", "Only pending encashment requests can be cancelled");
        this.status = Status.CANCELLED;
        this.decidedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getEmployeeId() { return employeeId; }
    public UUID getLeaveTypeId() { return leaveTypeId; }
    public int getLeaveYear() { return leaveYear; }
    public BigDecimal getDays() { return days; }
    public String getReason() { return reason; }
    public Status getStatus() { return status; }
    public UUID getDecidedBy() { return decidedBy; }
    public Instant getDecidedAt() { return decidedAt; }
    public String getDecisionComment() { return decisionComment; }
    public Instant getCreatedAt() { return createdAt; }
    public long getVersion() { return version; }
}
