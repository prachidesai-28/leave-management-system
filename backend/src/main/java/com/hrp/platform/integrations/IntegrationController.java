package com.hrp.platform.integrations;

import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/integrations")
public class IntegrationController {

    private final IntegrationService service;
    private final CurrentUserProvider users;

    public IntegrationController(IntegrationService service, CurrentUserProvider users) {
        this.service = service;
        this.users = users;
    }

    public record ConnectorTypeView(String type, String displayName, String description, boolean outbound, boolean inbound) {}

    /** Credentials are never returned; only whether one is configured. */
    public record IntegrationView(UUID id, String connectorType, String name, String baseUrl, boolean enabled,
                                  boolean credentialConfigured, Map<String, Object> settings, int timeoutMs, int maxRetries,
                                  int rateLimitPerMinute, String lastTestStatus, Instant lastTestAt, String lastError,
                                  Instant updatedAt, long version, String webhookPath) {}

    public record UpsertRequest(@NotBlank String connectorType, @NotBlank @Size(max = 150) String name,
                                @Size(max = 500) String baseUrl, boolean enabled, Map<String, Object> settings,
                                Integer timeoutMs, Integer maxRetries, Integer rateLimitPerMinute,
                                @Size(max = 4096) String credential, Boolean clearCredential, Long version) {
        IntegrationService.Upsert toUpsert() {
            return new IntegrationService.Upsert(connectorType, name, baseUrl, enabled, settings, timeoutMs, maxRetries,
                    rateLimitPerMinute, credential, clearCredential);
        }
    }

    @GetMapping("/connector-types")
    public List<ConnectorTypeView> types() {
        users.require(Permissions.INTEGRATION_MANAGE);
        return service.connectorTypes().stream()
                .map(t -> new ConnectorTypeView(t.type(), t.displayName(), t.description(), t.outbound(), t.inbound())).toList();
    }

    @GetMapping
    public List<IntegrationView> list() {
        CurrentUser user = users.require(Permissions.INTEGRATION_MANAGE);
        return service.list(user).stream().map(this::view).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public IntegrationView create(@Valid @RequestBody UpsertRequest body) {
        CurrentUser user = users.require(Permissions.INTEGRATION_MANAGE);
        return view(service.create(user, body.toUpsert()));
    }

    @PutMapping("/{id}")
    public IntegrationView update(@PathVariable UUID id, @Valid @RequestBody UpsertRequest body) {
        CurrentUser user = users.require(Permissions.INTEGRATION_MANAGE);
        return view(service.update(user, id, body.toUpsert(), body.version() == null ? -1 : body.version()));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        service.delete(users.require(Permissions.INTEGRATION_MANAGE), id);
    }

    @PostMapping("/{id}/test")
    public ConnectorType.TestResult test(@PathVariable UUID id) {
        return service.test(users.require(Permissions.INTEGRATION_MANAGE), id);
    }

    @GetMapping("/{id}/log")
    public List<Map<String, Object>> log(@PathVariable UUID id) {
        return service.recentLog(users.require(Permissions.INTEGRATION_MANAGE), id);
    }

    /** Public endpoint authenticated by HMAC signature only. Responds identically for unknown and invalid requests. */
    @PostMapping(value = "/webhooks/{id}", consumes = "application/json")
    public ResponseEntity<Map<String, Object>> webhook(@PathVariable UUID id,
                                                       @RequestHeader(value = WebhookSignatures.HEADER, required = false) String signature,
                                                       @RequestBody String body) {
        if (body.length() > 65_536) return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).build();
        boolean ok = service.receiveWebhook(id, signature, body);
        return ok ? ResponseEntity.accepted().body(Map.of("accepted", true))
                : ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("accepted", false));
    }

    private IntegrationView view(IntegrationConfiguration c) {
        boolean inbound = service.connectorTypes().stream().anyMatch(t -> t.type().equals(c.getConnectorType()) && t.inbound());
        return new IntegrationView(c.getId(), c.getConnectorType(), c.getName(), c.getBaseUrl(), c.isEnabled(),
                c.getCredentialsCiphertext() != null, c.getSettings(), c.getTimeoutMs(), c.getMaxRetries(), c.getRateLimitPerMinute(),
                c.getLastTestStatus(), c.getLastTestAt(), c.getLastError(), c.getUpdatedAt(), c.getVersion(),
                inbound ? "/api/v1/integrations/webhooks/" + c.getId() : null);
    }
}
