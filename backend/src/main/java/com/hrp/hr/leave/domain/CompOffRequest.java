package com.hrp.hr.leave.domain;

import com.hrp.platform.common.ApiException;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** An employee's claim for time off in lieu of a weekend or holiday worked. Approval credits the comp-off balance. */
@Entity
@Table(name = "comp_off_request")
public class CompOffRequest {

    public enum Status { PENDING, APPROVED, REJECTED, CANCELLED }

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "employee_id", nullable = false)
    private UUID employeeId;

    @Column(name = "work_date", nullable = false)
    private LocalDate workDate;

    @Column(nullable = false)
    private BigDecimal days;

    @Column(nullable = false)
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

    @Column(name = "expires_on")
    private LocalDate expiresOn;

    @Column(nullable = false)
    private boolean expired;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Version
    private long version;

    protected CompOffRequest() {}

    public CompOffRequest(UUID organizationId, UUID employeeId, LocalDate workDate, BigDecimal days, String reason, Instant now) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.employeeId = employeeId;
        this.workDate = workDate;
        this.days = days;
        this.reason = reason;
        this.createdAt = now;
    }

    public void decide(boolean approve, UUID actor, String comment, LocalDate expiresOn, Instant now) {
        if (status != Status.PENDING) throw ApiException.conflict("NOT_PENDING", "This comp-off request has already been decided");
        this.status = approve ? Status.APPROVED : Status.REJECTED;
        this.decidedBy = actor;
        this.decidedAt = now;
        this.decisionComment = comment;
        this.expiresOn = approve ? expiresOn : null;
    }

    public void cancel(Instant now) {
        if (status != Status.PENDING) throw ApiException.conflict("NOT_PENDING", "Only pending comp-off requests can be cancelled");
        this.status = Status.CANCELLED;
        this.decidedAt = now;
    }

    public void markExpired() { this.expired = true; }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getEmployeeId() { return employeeId; }
    public LocalDate getWorkDate() { return workDate; }
    public BigDecimal getDays() { return days; }
    public String getReason() { return reason; }
    public Status getStatus() { return status; }
    public UUID getDecidedBy() { return decidedBy; }
    public Instant getDecidedAt() { return decidedAt; }
    public String getDecisionComment() { return decisionComment; }
    public LocalDate getExpiresOn() { return expiresOn; }
    public boolean isExpired() { return expired; }
    public Instant getCreatedAt() { return createdAt; }
    public long getVersion() { return version; }
}
