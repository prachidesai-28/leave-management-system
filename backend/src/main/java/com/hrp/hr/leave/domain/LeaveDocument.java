package com.hrp.hr.leave.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** Supporting document. Content is never sent to AI providers or included in events. */
@Entity
@Table(name = "leave_document")
public class LeaveDocument {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "leave_request_id", nullable = false)
    private UUID leaveRequestId;

    @Column(name = "file_name", nullable = false)
    private String fileName;

    @Column(name = "content_type", nullable = false)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(nullable = false)
    private String sha256;

    @Basic(fetch = FetchType.LAZY)
    @Column(nullable = false)
    private byte[] content;

    @Column(name = "uploaded_by", nullable = false)
    private UUID uploadedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected LeaveDocument() {}

    public LeaveDocument(UUID organizationId, UUID leaveRequestId, String fileName, String contentType, byte[] content,
                         String sha256, UUID uploadedBy, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.leaveRequestId = leaveRequestId;
        this.fileName = fileName;
        this.contentType = contentType;
        this.sizeBytes = content.length;
        this.content = content;
        this.sha256 = sha256;
        this.uploadedBy = uploadedBy;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getLeaveRequestId() { return leaveRequestId; }
    public String getFileName() { return fileName; }
    public String getContentType() { return contentType; }
    public long getSizeBytes() { return sizeBytes; }
    public String getSha256() { return sha256; }
    public byte[] getContent() { return content; }
    public UUID getUploadedBy() { return uploadedBy; }
    public Instant getCreatedAt() { return createdAt; }
}
