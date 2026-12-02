package com.hrp.hr.leave.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** Immutable history of every workflow transition (submission, decision, cancellation). */
@Entity
@Table(name = "approval_decision")
public class ApprovalDecision {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "leave_request_id", nullable = false)
    private UUID leaveRequestId;

    @Column(name = "actor_user_id", nullable = false)
    private UUID actorUserId;

    @Column(name = "from_status", nullable = false)
    private String fromStatus;

    @Column(name = "to_status", nullable = false)
    private String toStatus;

    private String comment;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ApprovalDecision() {}

    public ApprovalDecision(UUID organizationId, UUID leaveRequestId, UUID actorUserId, LeaveStatus from, LeaveStatus to,
                            String comment, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.leaveRequestId = leaveRequestId;
        this.actorUserId = actorUserId;
        this.fromStatus = from.name();
        this.toStatus = to.name();
        this.comment = comment;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getLeaveRequestId() { return leaveRequestId; }
    public UUID getActorUserId() { return actorUserId; }
    public String getFromStatus() { return fromStatus; }
    public String getToStatus() { return toStatus; }
    public String getComment() { return comment; }
    public Instant getCreatedAt() { return createdAt; }
}
