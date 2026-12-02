package com.hrp.platform.integrations;

import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.security.CurrentUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class IntegrationService {

    private final IntegrationConfigurationRepository repository;
    private final Map<String, ConnectorType> types;
    private final SecretCipher cipher;
    private final UrlSafetyValidator urlValidator;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Map<UUID, Deque<Long>> rateWindows = new ConcurrentHashMap<>();

    public IntegrationService(IntegrationConfigurationRepository repository, List<ConnectorType> types, SecretCipher cipher,
                              UrlSafetyValidator urlValidator, AuditService audit, JdbcTemplate jdbc, Clock clock) {
        this.repository = repository;
        this.types = types.stream().collect(Collectors.toMap(ConnectorType::type, Function.identity()));
        this.cipher = cipher;
        this.urlValidator = urlValidator;
        this.audit = audit;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public Collection<ConnectorType> connectorTypes() {
        return types.values();
    }

    public record Upsert(String connectorType, String name, String baseUrl, boolean enabled, Map<String, Object> settings,
                         Integer timeoutMs, Integer maxRetries, Integer rateLimitPerMinute, String credential, Boolean clearCredential) {}

    public List<IntegrationConfiguration> list(CurrentUser user) {
        return repository.findByOrganizationIdOrderByName(user.organizationId());
    }

    @Transactional
    public IntegrationConfiguration create(CurrentUser user, Upsert req) {
        ConnectorType type = type(req.connectorType());
        IntegrationConfiguration cfg = new IntegrationConfiguration(user.organizationId(), type.type(), req.name().trim());
        apply(cfg, type, req);
        repository.save(cfg);
        audit.record(user, "integration.created", "integration", cfg.getId(),
                Map.of("connectorType", type.type(), "name", cfg.getName(), "credentialSet", cfg.getCredentialsCiphertext() != null));
        return cfg;
    }

    @Transactional
    public IntegrationConfiguration update(CurrentUser user, UUID id, Upsert req, long expectedVersion) {
        IntegrationConfiguration cfg = get(user, id);
        if (cfg.getVersion() != expectedVersion) throw ApiException.conflict("STALE_DATA", "This connector was changed by someone else. Refresh and try again.");
        apply(cfg, type(cfg.getConnectorType()), req);
        repository.save(cfg);
        audit.record(user, "integration.updated", "integration", id,
                Map.of("enabled", cfg.isEnabled(), "credentialChanged", req.credential() != null || Boolean.TRUE.equals(req.clearCredential())));
        return cfg;
    }

    @Transactional
    public void delete(CurrentUser user, UUID id) {
        IntegrationConfiguration cfg = get(user, id);
        repository.delete(cfg);
        audit.record(user, "integration.deleted", "integration", id, Map.of("name", cfg.getName()));
    }

    @Transactional
    public ConnectorType.TestResult test(CurrentUser user, UUID id) {
        IntegrationConfiguration cfg = get(user, id);
        ConnectorType type = type(cfg.getConnectorType());
        checkRateLimit(cfg);
        ConnectorType.TestResult result;
        try {
            result = type.test(context(cfg, type));
        } catch (ApiException e) {
            result = new ConnectorType.TestResult(false, e.getMessage());
        }
        cfg.recordTest(result.success(), result.message(), clock.instant());
        repository.save(cfg);
        log(cfg.getId(), "OUTBOUND", result.success() ? "SUCCESS" : "FAILED", "Connection test: " + result.message());
        audit.record(user, "integration.tested", "integration", id, Map.of("success", result.success()));
        return result;
    }

    /** Inbound webhook verification. Returns true when the signature is valid and the payload was recorded. */
    @Transactional
    public boolean receiveWebhook(UUID id, String signature, String body) {
        Optional<IntegrationConfiguration> found = repository.findById(id);
        if (found.isEmpty() || !found.get().isEnabled()) return false;
        IntegrationConfiguration cfg = found.get();
        ConnectorType type = types.get(cfg.getConnectorType());
        if (type == null || !type.inbound() || cfg.getCredentialsCiphertext() == null) return false;
        String secret = cipher.decrypt(cfg.getCredentialsCiphertext());
        boolean valid = WebhookSignatures.verify(secret, signature, body, clock.instant().getEpochSecond());
        log(cfg.getId(), "INBOUND", valid ? "ACCEPTED" : "REJECTED",
                valid ? "Signed webhook accepted (" + body.length() + " bytes)" : "Signature verification failed");
        return valid;
    }

    public List<Map<String, Object>> recentLog(CurrentUser user, UUID id) {
        get(user, id);
        return jdbc.queryForList("select direction, status, summary, created_at from integration_event_log where integration_id = ? order by created_at desc limit 50", id);
    }

    public IntegrationConfiguration get(CurrentUser user, UUID id) {
        return repository.findByIdAndOrganizationId(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Integration"));
    }

    private void apply(IntegrationConfiguration cfg, ConnectorType type, Upsert req) {
        String url = req.baseUrl() == null || req.baseUrl().isBlank() ? null : req.baseUrl().trim();
        if (type.outbound()) {
            if (url == null) throw ApiException.badRequest("URL_REQUIRED", "This connector requires a destination URL");
            urlValidator.validate(url);
        } else {
            url = null;
        }
        List<String> problems = type.validateSettings(req.settings() == null ? Map.of() : req.settings());
        if (!problems.isEmpty()) throw ApiException.unprocessable("INVALID_SETTINGS", String.join("; ", problems));
        int timeout = clamp(req.timeoutMs(), 5000, 500, 30000);
        int retries = clamp(req.maxRetries(), 2, 0, 5);
        int rate = clamp(req.rateLimitPerMinute(), 30, 1, 600);
        cfg.update(req.name().trim(), url, req.enabled(), req.settings(), timeout, retries, rate);
        if (Boolean.TRUE.equals(req.clearCredential())) cfg.setCredentialsCiphertext(null);
        if (req.credential() != null && !req.credential().isBlank()) {
            if (req.credential().length() > 4096) throw ApiException.badRequest("CREDENTIAL_TOO_LONG", "Credential is too long");
            cfg.setCredentialsCiphertext(cipher.encrypt(req.credential()));
        }
    }

    private ConnectorContext context(IntegrationConfiguration cfg, ConnectorType type) {
        URI uri = cfg.getBaseUrl() == null ? null : URI.create(cfg.getBaseUrl());
        String credential = cfg.getCredentialsCiphertext() == null ? null : cipher.decrypt(cfg.getCredentialsCiphertext());
        Duration timeout = Duration.ofMillis(cfg.getTimeoutMs());
        return new ConnectorContext(uri, credential, cfg.getSettings(), timeout, new OutboundHttp(urlValidator, timeout));
    }

    private void checkRateLimit(IntegrationConfiguration cfg) {
        long now = clock.millis();
        Deque<Long> window = rateWindows.computeIfAbsent(cfg.getId(), k -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && now - window.peekFirst() > 60_000) window.pollFirst();
            if (window.size() >= cfg.getRateLimitPerMinute()) {
                throw new ApiException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Connector rate limit reached");
            }
            window.addLast(now);
        }
    }

    private void log(UUID integrationId, String direction, String status, String summary) {
        jdbc.update("insert into integration_event_log (id, integration_id, direction, status, summary, created_at) values (?, ?, ?, ?, ?, ?)",
                UUID.randomUUID(), integrationId, direction, status, summary.length() > 500 ? summary.substring(0, 500) : summary,
                Timestamp.from(Instant.now(clock)));
    }

    private ConnectorType type(String code) {
        ConnectorType t = types.get(code);
        if (t == null) throw ApiException.badRequest("UNKNOWN_CONNECTOR", "Unknown connector type");
        return t;
    }

    private static int clamp(Integer v, int def, int min, int max) {
        if (v == null) return def;
        return Math.max(min, Math.min(max, v));
    }
}
