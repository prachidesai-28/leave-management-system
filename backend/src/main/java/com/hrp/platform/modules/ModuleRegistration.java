package com.hrp.platform.modules;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "module_registration")
public class ModuleRegistration {

    public enum Status { ACTIVE, INACTIVE, FAILED, PLANNED }

    @Id
    @Column(name = "module_id")
    private String moduleId;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String version;

    @Column(name = "api_version", nullable = false)
    private String apiVersion;

    private String description;

    @Column(nullable = false)
    private String kind;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "installed_at")
    private Instant installedAt;

    @Column(name = "activated_at")
    private Instant activatedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "failure_reason")
    private String failureReason;

    @Version
    @Column(name = "version_lock")
    private long versionLock;

    protected ModuleRegistration() {}

    public ModuleRegistration(String moduleId) {
        this.moduleId = moduleId;
        this.updatedAt = Instant.now();
    }

    public void applyDescriptor(ModuleDescriptor d) {
        this.name = d.name();
        this.version = d.version();
        this.apiVersion = d.apiVersion();
        this.description = d.description();
        this.kind = d.kind().name();
        this.updatedAt = Instant.now();
    }

    public String getModuleId() { return moduleId; }
    public String getName() { return name; }
    public String getVersion() { return version; }
    public String getApiVersion() { return apiVersion; }
    public String getDescription() { return description; }
    public String getKind() { return kind; }
    public Status getStatus() { return status; }
    public Instant getInstalledAt() { return installedAt; }
    public Instant getActivatedAt() { return activatedAt; }
    public String getFailureReason() { return failureReason; }

    public void setStatus(Status status, String failureReason, Instant now) {
        this.status = status;
        this.failureReason = failureReason;
        this.updatedAt = now;
        if (status == Status.ACTIVE) this.activatedAt = now;
    }

    public void markInstalled(Instant now) {
        if (installedAt == null) installedAt = now;
    }
}
