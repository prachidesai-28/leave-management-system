package com.hrp.hr.leave.domain;

import jakarta.persistence.*;

import java.util.UUID;

@Entity
@Table(name = "leave_type")
public class LeaveType {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(nullable = false)
    private String code;

    @Column(nullable = false)
    private String name;

    private String description;

    @Column(nullable = false)
    private String color;

    @Column(name = "allow_half_day", nullable = false)
    private boolean allowHalfDay = true;

    /** Medical leave: reasons and documents are restricted to the employee and holders of leave.medical.read. */
    @Column(nullable = false)
    private boolean medical;

    @Column(nullable = false)
    private boolean active = true;

    @Version
    private long version;

    protected LeaveType() {}

    public LeaveType(UUID organizationId, String code, String name, String color, boolean medical) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.code = code;
        this.name = name;
        this.color = color;
        this.medical = medical;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public String getColor() { return color; }
    public boolean isAllowHalfDay() { return allowHalfDay; }
    public boolean isMedical() { return medical; }
    public boolean isActive() { return active; }
    public long getVersion() { return version; }

    public void setName(String name) { this.name = name; }
    public void setDescription(String description) { this.description = description; }
    public void setColor(String color) { this.color = color; }
    public void setAllowHalfDay(boolean allowHalfDay) { this.allowHalfDay = allowHalfDay; }
    public void setMedical(boolean medical) { this.medical = medical; }
    public void setActive(boolean active) { this.active = active; }
}
