package com.hrp.hr.leave.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** A user's private iCal feed link. Only the SHA-256 hash of the secret token is stored. */
@Entity
@Table(name = "calendar_feed")
public class CalendarFeed {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "token_hash", nullable = false)
    private String tokenHash;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    protected CalendarFeed() {}

    public CalendarFeed(UUID userId, UUID organizationId, String tokenHash, Instant now) {
        this.userId = userId;
        this.organizationId = organizationId;
        this.tokenHash = tokenHash;
        this.createdAt = now;
    }

    public void used(Instant now) { this.lastUsedAt = now; }

    public UUID getUserId() { return userId; }
    public UUID getOrganizationId() { return organizationId; }
    public String getTokenHash() { return tokenHash; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getLastUsedAt() { return lastUsedAt; }
}
