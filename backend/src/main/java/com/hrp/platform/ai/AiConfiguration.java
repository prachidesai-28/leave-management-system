package com.hrp.platform.ai;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "ai_configuration")
public class AiConfiguration {

    @Id
    @Column(name = "organization_id")
    private UUID organizationId;

    /** NONE = deterministic assistant only; otherwise one of the provider adapters (ANTHROPIC, GEMINI, GROQ, OPENAI, OPENAI_COMPATIBLE). */
    @Column(nullable = false)
    private String provider = "NONE";

    @Column(nullable = false)
    private String model = "claude-opus-5-5";

    /** Only for OPENAI_COMPATIBLE; validated against the outbound host allowlist. */
    @Column(name = "base_url")
    private String baseUrl;

    /** Encrypted with SecretCipher. Never returned by any API. */
    @Column(name = "api_key_ciphertext")
    private String apiKeyCiphertext;

    @Column(nullable = false)
    private boolean enabled = true;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private Map<String, Boolean> features = new HashMap<>();

    @Column(name = "max_output_tokens", nullable = false)
    private int maxOutputTokens = 4096;

    @Column(name = "daily_token_budget", nullable = false)
    private int dailyTokenBudget = 500_000;

    @Column(name = "requests_per_minute_per_user", nullable = false)
    private int requestsPerMinutePerUser = 10;

    @Column(name = "timeout_ms", nullable = false)
    private int timeoutMs = 60_000;

    /** When false, employee names/emails/codes are pseudonymized before data reaches the provider. */
    @Column(name = "allow_employee_data_to_provider", nullable = false)
    private boolean allowEmployeeDataToProvider;

    @Column(name = "conversation_retention_days", nullable = false)
    private int conversationRetentionDays = 30;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Version
    private long version;

    protected AiConfiguration() {}

    public AiConfiguration(UUID organizationId) {
        this.organizationId = organizationId;
    }

    public boolean featureEnabled(AiFeature f) {
        return features.getOrDefault(f.name(), true);
    }

    public UUID getOrganizationId() { return organizationId; }
    public String getProvider() { return provider; }
    public String getModel() { return model; }
    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; touch(); }
    public String getApiKeyCiphertext() { return apiKeyCiphertext; }
    public boolean isEnabled() { return enabled; }
    public Map<String, Boolean> getFeatures() { return features; }
    public int getMaxOutputTokens() { return maxOutputTokens; }
    public int getDailyTokenBudget() { return dailyTokenBudget; }
    public int getRequestsPerMinutePerUser() { return requestsPerMinutePerUser; }
    public int getTimeoutMs() { return timeoutMs; }
    public boolean isAllowEmployeeDataToProvider() { return allowEmployeeDataToProvider; }
    public int getConversationRetentionDays() { return conversationRetentionDays; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getVersion() { return version; }

    public void setProvider(String provider, String model) { this.provider = provider; this.model = model; touch(); }
    public void setApiKeyCiphertext(String c) { this.apiKeyCiphertext = c; touch(); }
    public void setEnabled(boolean enabled) { this.enabled = enabled; touch(); }
    public void setFeatures(Map<String, Boolean> features) { this.features = new HashMap<>(features); touch(); }
    public void setLimits(int maxOutputTokens, int dailyTokenBudget, int rpm, int timeoutMs) {
        this.maxOutputTokens = maxOutputTokens;
        this.dailyTokenBudget = dailyTokenBudget;
        this.requestsPerMinutePerUser = rpm;
        this.timeoutMs = timeoutMs;
        touch();
    }
    public void setPrivacy(boolean allowEmployeeData, int retentionDays) {
        this.allowEmployeeDataToProvider = allowEmployeeData;
        this.conversationRetentionDays = retentionDays;
        touch();
    }
    public void setUpdatedBy(UUID by) { this.updatedBy = by; }

    private void touch() { this.updatedAt = Instant.now(); }
}
