package com.hrp.hr.leave.domain;

import jakarta.persistence.*;

import java.util.UUID;

@Entity
@Table(name = "policy_document_section")
public class PolicyDocumentSection {

    @Id
    private UUID id;

    @Column(name = "document_id", nullable = false, insertable = false, updatable = false)
    private UUID documentId;

    @Column(nullable = false)
    private int ordinal;

    @Column(nullable = false)
    private String anchor;

    @Column(nullable = false)
    private String heading;

    @Column(nullable = false)
    private String body;

    protected PolicyDocumentSection() {}

    public PolicyDocumentSection(UUID documentId, int ordinal, String anchor, String heading, String body) {
        this.id = UUID.randomUUID();
        this.documentId = documentId;
        this.ordinal = ordinal;
        this.anchor = anchor;
        this.heading = heading;
        this.body = body;
    }

    public UUID getId() { return id; }
    public UUID getDocumentId() { return documentId; }
    public int getOrdinal() { return ordinal; }
    public String getAnchor() { return anchor; }
    public String getHeading() { return heading; }
    public String getBody() { return body; }
}
