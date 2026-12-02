package com.hrp.hr.employees.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "department")
public class Department {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(nullable = false)
    private String code;

    @Column(nullable = false)
    private String name;

    @Column(name = "parent_id")
    private UUID parentId;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Version
    private long version;

    protected Department() {}

    public Department(UUID organizationId, String code, String name) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.code = code;
        this.name = name;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public UUID getParentId() { return parentId; }
    public boolean isActive() { return active; }
    public long getVersion() { return version; }

    public void setCode(String code) { this.code = code; }
    public void setName(String name) { this.name = name; }
    public void setParentId(UUID parentId) { this.parentId = parentId; }
    public void setActive(boolean active) { this.active = active; }
}
