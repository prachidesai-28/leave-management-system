package com.hrp.hr.leave.domain;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.util.UUID;

/** Staffing threshold for a department (or the organization default when departmentId is null). */
@Entity
@Table(name = "staffing_rule")
public class StaffingRule {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "department_id")
    private UUID departmentId;

    @Column(name = "max_absent_percent", nullable = false)
    private BigDecimal maxAbsentPercent;

    @Column(name = "min_present")
    private Integer minPresent;

    @Column(nullable = false)
    private boolean active = true;

    @Version
    private long version;

    protected StaffingRule() {}

    public StaffingRule(UUID organizationId, UUID departmentId, BigDecimal maxAbsentPercent, Integer minPresent) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.departmentId = departmentId;
        this.maxAbsentPercent = maxAbsentPercent;
        this.minPresent = minPresent;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getDepartmentId() { return departmentId; }
    public BigDecimal getMaxAbsentPercent() { return maxAbsentPercent; }
    public Integer getMinPresent() { return minPresent; }
    public boolean isActive() { return active; }
    public long getVersion() { return version; }

    public void update(BigDecimal maxAbsentPercent, Integer minPresent, boolean active) {
        this.maxAbsentPercent = maxAbsentPercent;
        this.minPresent = minPresent;
        this.active = active;
    }
}
