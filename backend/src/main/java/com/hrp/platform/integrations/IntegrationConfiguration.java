package com.hrp.platform.integrations;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "integration_configuration")
public class IntegrationConfiguration {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "connector_type", nullable = false)
    private String connectorType;

    @Column(nullable = false)
    private String name;

    @Column(name = "base_url")
    private String baseUrl;

    @Column(nullable = false)
    private boolean enabled;

    /** Encrypted with {@link SecretCipher}; never returned by the API. */
    @Column(name = "credentials_ciphertext")
    private String credentialsCiphertext;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private Map<String, Object> settings = new HashMap<>();

    @Column(name = "timeout_ms", nullable = false)
    private int timeoutMs = 5000;

    @Column(name = "max_retries", nullable = false)
    private int maxRetries = 2;

    @Column(name = "rate_limit_per_minute", nullable = false)
    private int rateLimitPerMinute = 30;

    @Column(name = "last_test_status")
    private String lastTestStatus;

    @Column(name = "last_test_at")
    private Instant lastTestAt;

    @Column(name = "last_error")
    private String lastError;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @Version
    private long version;

    protected IntegrationConfiguration() {}

    public IntegrationConfiguration(UUID organizationId, String connectorType, String name) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.connectorType = connectorType;
        this.name = name;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public String getConnectorType() { return connectorType; }
    public String getName() { return name; }
    public String getBaseUrl() { return baseUrl; }
    public boolean isEnabled() { return enabled; }
    public String getCredentialsCiphertext() { return credentialsCiphertext; }
    public Map<String, Object> getSettings() { return settings; }
    public int getTimeoutMs() { return timeoutMs; }
    public int getMaxRetries() { return maxRetries; }
    public int getRateLimitPerMinute() { return rateLimitPerMinute; }
    public String getLastTestStatus() { return lastTestStatus; }
    public Instant getLastTestAt() { return lastTestAt; }
    public String getLastError() { return lastError; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getVersion() { return version; }

    public void update(String name, String baseUrl, boolean enabled, Map<String, Object> settings, int timeoutMs, int maxRetries, int rateLimit) {
        this.name = name;
        this.baseUrl = baseUrl;
        this.enabled = enabled;
        this.settings = settings == null ? new HashMap<>() : new HashMap<>(settings);
        this.timeoutMs = timeoutMs;
        this.maxRetries = maxRetries;
        this.rateLimitPerMinute = rateLimit;
        this.updatedAt = Instant.now();
    }

    public void setCredentialsCiphertext(String c) { this.credentialsCiphertext = c; this.updatedAt = Instant.now(); }

    public void recordTest(boolean success, String message, Instant at) {
        this.lastTestStatus = success ? "SUCCESS" : "FAILED";
        this.lastTestAt = at;
        this.lastError = success ? null : (message != null && message.length() > 500 ? message.substring(0, 500) : message);
    }
}
