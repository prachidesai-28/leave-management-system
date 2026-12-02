package com.hrp.hr.leave.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Versioned, human-readable leave policy text used for policy Q&A (retrieval) and employee reference. */
@Entity
@Table(name = "policy_document")
public class PolicyDocument {

    public enum Status { DRAFT, PUBLISHED, ARCHIVED }

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(nullable = false)
    private String title;

    @Column(name = "version_label", nullable = false)
    private String versionLabel;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.DRAFT;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "document_id", nullable = false)
    @OrderBy("ordinal")
    private List<PolicyDocumentSection> sections = new ArrayList<>();

    protected PolicyDocument() {}

    public PolicyDocument(UUID organizationId, String title, String versionLabel, LocalDate effectiveFrom, UUID createdBy) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.title = title;
        this.versionLabel = versionLabel;
        this.effectiveFrom = effectiveFrom;
        this.createdBy = createdBy;
    }

    public void replaceSections(List<PolicyDocumentSection> newSections) {
        sections.clear();
        sections.addAll(newSections);
    }

    public void publish(Instant now) {
        this.status = Status.PUBLISHED;
        this.publishedAt = now;
    }

    public void archive() {
        this.status = Status.ARCHIVED;
    }

    public void updateMeta(String title, String versionLabel, LocalDate effectiveFrom) {
        this.title = title;
        this.versionLabel = versionLabel;
        this.effectiveFrom = effectiveFrom;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public String getTitle() { return title; }
    public String getVersionLabel() { return versionLabel; }
    public LocalDate getEffectiveFrom() { return effectiveFrom; }
    public Status getStatus() { return status; }
    public Instant getPublishedAt() { return publishedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public List<PolicyDocumentSection> getSections() { return sections; }
}
