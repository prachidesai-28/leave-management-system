package com.hrp.platform.security;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** Only the SHA-256 hash of a refresh token is stored. */
@Entity
@Table(name = "refresh_token")
public class RefreshToken {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "family_id", nullable = false)
    private UUID familyId;

    @Column(name = "token_hash", nullable = false, unique = true)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "replaced_by")
    private UUID replacedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "user_agent")
    private String userAgent;

    protected RefreshToken() {}

    public RefreshToken(UUID id, UUID userId, UUID familyId, String tokenHash, Instant expiresAt, Instant now, String userAgent) {
        this.id = id;
        this.userId = userId;
        this.familyId = familyId;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
        this.createdAt = now;
        this.userAgent = userAgent == null ? null : userAgent.substring(0, Math.min(300, userAgent.length()));
    }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public UUID getFamilyId() { return familyId; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getRevokedAt() { return revokedAt; }

    public boolean isUsable(Instant now) { return revokedAt == null && expiresAt.isAfter(now); }

    public void revoke(Instant now, UUID replacedBy) {
        if (this.revokedAt == null) this.revokedAt = now;
        this.replacedBy = replacedBy;
    }
}
