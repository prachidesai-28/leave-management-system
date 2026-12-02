package com.hrp.hr.leave.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * An objective, rule-detected condition for HR review. Exceptions describe data conditions only;
 * they never label an employee's character or intent.
 */
@Entity
@Table(name = "leave_exception")
public class LeaveException {

    public enum Status { OPEN, ACKNOWLEDGED, RESOLVED, DISMISSED }
    public enum Severity { LOW, MEDIUM, HIGH }

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "exception_type", nullable = false)
    private String type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Severity severity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.OPEN;

    @Column(name = "subject_type", nullable = false)
    private String subjectType;

    @Column(name = "subject_id", nullable = false)
    private String subjectId;

    @Column(name = "employee_id")
    private UUID employeeId;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false)
    private String reason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private Map<String, Object> evidence = new HashMap<>();

    @Column(name = "dedupe_key", nullable = false, unique = true)
    private String dedupeKey;

    @Column(name = "detected_at", nullable = false)
    private Instant detectedAt;

    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "resolved_by")
    private UUID resolvedBy;

    @Column(name = "resolution_note")
    private String resolutionNote;

    @Version
    private long version;

    protected LeaveException() {}

    public LeaveException(UUID organizationId, String type, Severity severity, String subjectType, String subjectId,
                          UUID employeeId, String title, String reason, Map<String, Object> evidence, String dedupeKey, Instant now) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.type = type;
        this.severity = severity;
        this.subjectType = subjectType;
        this.subjectId = subjectId;
        this.employeeId = employeeId;
        this.title = title;
        this.reason = reason;
        this.evidence = new HashMap<>(evidence);
        this.dedupeKey = dedupeKey;
        this.detectedAt = now;
        this.lastSeenAt = now;
    }

    public void refresh(Severity severity, String title, String reason, Map<String, Object> evidence, Instant now) {
        this.severity = severity;
        this.title = title;
        this.reason = reason;
        this.evidence = new HashMap<>(evidence);
        this.lastSeenAt = now;
        if (status == Status.RESOLVED && resolvedBy == null) {
            // Auto-resolved earlier but the condition re-appeared.
            status = Status.OPEN;
            resolvedAt = null;
            resolutionNote = null;
        }
    }

    public void close(Status target, UUID actor, String note, Instant now) {
        this.status = target;
        this.resolvedBy = actor;
        this.resolutionNote = note;
        this.resolvedAt = target == Status.ACKNOWLEDGED ? null : now;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public String getType() { return type; }
    public Severity getSeverity() { return severity; }
    public Status getStatus() { return status; }
    public String getSubjectType() { return subjectType; }
    public String getSubjectId() { return subjectId; }
    public UUID getEmployeeId() { return employeeId; }
    public String getTitle() { return title; }
    public String getReason() { return reason; }
    public Map<String, Object> getEvidence() { return evidence; }
    public String getDedupeKey() { return dedupeKey; }
    public Instant getDetectedAt() { return detectedAt; }
    public Instant getLastSeenAt() { return lastSeenAt; }
    public Instant getResolvedAt() { return resolvedAt; }
    public UUID getResolvedBy() { return resolvedBy; }
    public String getResolutionNote() { return resolutionNote; }
    public long getVersion() { return version; }
}
