package com.hrp.hr.leave.domain;

import com.hrp.platform.common.ApiException;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Work from home or on-duty (official work away from the office). Approved by the manager; no leave balance is charged. */
@Entity
@Table(name = "work_request")
public class WorkRequest {

    public enum Kind { WFH, ON_DUTY }

    public enum Status { PENDING, APPROVED, REJECTED, CANCELLED }

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "employee_id", nullable = false)
    private UUID employeeId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Kind kind;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    @Column(nullable = false)
    private BigDecimal days;

    private String place;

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

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Version
    private long version;

    protected WorkRequest() {}

    public WorkRequest(UUID organizationId, UUID employeeId, Kind kind, LocalDate startDate, LocalDate endDate, BigDecimal days,
                       String place, String reason, Instant now) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.employeeId = employeeId;
        this.kind = kind;
        this.startDate = startDate;
        this.endDate = endDate;
        this.days = days;
        this.place = place;
        this.reason = reason;
        this.createdAt = now;
    }

    public void decide(boolean approve, UUID actor, String comment, Instant now) {
        if (status != Status.PENDING) throw ApiException.conflict("NOT_PENDING", "This request has already been decided");
        this.status = approve ? Status.APPROVED : Status.REJECTED;
        this.decidedBy = actor;
        this.decidedAt = now;
        this.decisionComment = comment;
    }

    /** Pending requests, and approved ones that have not started yet, can be withdrawn. */
    public void cancel(LocalDate today, Instant now) {
        boolean ok = status == Status.PENDING || (status == Status.APPROVED && startDate.isAfter(today));
        if (!ok) throw ApiException.conflict("NOT_CANCELLABLE", "Only pending requests, or approved ones that have not started, can be cancelled");
        this.status = Status.CANCELLED;
        this.decidedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getEmployeeId() { return employeeId; }
    public Kind getKind() { return kind; }
    public LocalDate getStartDate() { return startDate; }
    public LocalDate getEndDate() { return endDate; }
    public BigDecimal getDays() { return days; }
    public String getPlace() { return place; }
    public String getReason() { return reason; }
    public Status getStatus() { return status; }
    public UUID getDecidedBy() { return decidedBy; }
    public Instant getDecidedAt() { return decidedAt; }
    public String getDecisionComment() { return decisionComment; }
    public Instant getCreatedAt() { return createdAt; }
    public long getVersion() { return version; }
}
