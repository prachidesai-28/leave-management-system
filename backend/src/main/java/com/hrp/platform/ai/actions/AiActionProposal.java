package com.hrp.platform.ai.actions;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** An action prepared by the assistant. Nothing changes until an authorized human confirms it. */
@Entity
@Table(name = "ai_action_proposal")
public class AiActionProposal {

    public enum Status { PROPOSED, EXECUTED, REJECTED, FAILED, EXPIRED }

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "proposed_by", nullable = false)
    private UUID proposedBy;

    @Column(name = "action_type", nullable = false)
    private String actionType;

    @Column(nullable = false)
    private String title;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private Map<String, Object> payload = new HashMap<>();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private Map<String, Object> preview = new HashMap<>();

    @Column(name = "affected_count", nullable = false)
    private int affectedCount;

    @Column(name = "requires_bulk_confirmation", nullable = false)
    private boolean requiresBulkConfirmation;

    @Column(name = "required_permission", nullable = false)
    private String requiredPermission;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PROPOSED;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> result;

    private String error;

    @Version
    private long version;

    protected AiActionProposal() {}

    public AiActionProposal(UUID organizationId, UUID proposedBy, String actionType, String title, Map<String, Object> payload,
                            Map<String, Object> preview, int affectedCount, boolean bulk, String requiredPermission,
                            Instant now, Instant expiresAt) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.proposedBy = proposedBy;
        this.actionType = actionType;
        this.title = title;
        this.payload = new HashMap<>(payload);
        this.preview = new HashMap<>(preview);
        this.affectedCount = affectedCount;
        this.requiresBulkConfirmation = bulk;
        this.requiredPermission = requiredPermission;
        this.createdAt = now;
        this.expiresAt = expiresAt;
    }

    public void decide(Status status, UUID actor, Instant now, Map<String, Object> result, String error) {
        this.status = status;
        this.decidedBy = actor;
        this.decidedAt = now;
        this.result = result;
        this.error = error == null ? null : (error.length() > 1000 ? error.substring(0, 1000) : error);
    }

    /** Phrase the user must type for bulk operations, derived from the proposal so it cannot be pre-filled by the model. */
    public String confirmationPhrase() {
        return requiresBulkConfirmation ? "CONFIRM " + affectedCount : null;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getProposedBy() { return proposedBy; }
    public String getActionType() { return actionType; }
    public String getTitle() { return title; }
    public Map<String, Object> getPayload() { return payload; }
    public Map<String, Object> getPreview() { return preview; }
    public int getAffectedCount() { return affectedCount; }
    public boolean isRequiresBulkConfirmation() { return requiresBulkConfirmation; }
    public String getRequiredPermission() { return requiredPermission; }
    public Status getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public UUID getDecidedBy() { return decidedBy; }
    public Instant getDecidedAt() { return decidedAt; }
    public Map<String, Object> getResult() { return result; }
    public String getError() { return error; }
    public long getVersion() { return version; }
}
