package com.hrp.hr.leave.domain;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "leave_settings")
public class LeaveSettings {

    @Id
    @Column(name = "organization_id")
    private UUID organizationId;

    @Column(name = "approval_sla_hours", nullable = false)
    private int approvalSlaHours = 48;

    @Column(name = "large_adjustment_threshold", nullable = false)
    private BigDecimal largeAdjustmentThreshold = new BigDecimal("5");

    @Column(name = "max_document_bytes", nullable = false)
    private int maxDocumentBytes = 5 * 1024 * 1024;

    @Version
    private long version;

    protected LeaveSettings() {}

    public LeaveSettings(UUID organizationId) {
        this.organizationId = organizationId;
    }

    public UUID getOrganizationId() { return organizationId; }
    public int getApprovalSlaHours() { return approvalSlaHours; }
    public BigDecimal getLargeAdjustmentThreshold() { return largeAdjustmentThreshold; }
    public int getMaxDocumentBytes() { return maxDocumentBytes; }
    public long getVersion() { return version; }

    public void update(int slaHours, BigDecimal threshold, int maxDocumentBytes) {
        this.approvalSlaHours = slaHours;
        this.largeAdjustmentThreshold = threshold;
        this.maxDocumentBytes = maxDocumentBytes;
    }
}
