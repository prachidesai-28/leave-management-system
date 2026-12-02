package com.hrp.platform.ai;

import com.hrp.platform.ai.provider.AiProvider;
import com.hrp.platform.ai.provider.ProviderConfiguration;
import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.integrations.SecretCipher;
import com.hrp.platform.integrations.UrlSafetyValidator;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.Permissions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * AI configuration per organization. Provider API keys are entered by an administrator, stored
 * encrypted, and never returned to any client. Feature switches/limits ({@code ai.features.manage})
 * are separate from provider credentials ({@code ai.provider.manage}).
 */
@Service
public class AiConfigService {

    private final AiConfigurationRepository repository;
    private final Map<String, AiProvider> providers;
    private final SecretCipher cipher;
    private final UrlSafetyValidator urlValidator;
    private final AuditService audit;
    private final String bootstrapAnthropicKey;
    private final String bootstrapGeminiKey;
    private final String defaultProvider;

    public AiConfigService(AiConfigurationRepository repository, List<AiProvider> providers, SecretCipher cipher,
                           UrlSafetyValidator urlValidator, AuditService audit,
                           @Value("${hrp.ai.anthropic.api-key:}") String bootstrapAnthropicKey,
                           @Value("${hrp.ai.gemini.api-key:}") String bootstrapGeminiKey,
                           @Value("${hrp.ai.default-provider:GEMINI}") String defaultProvider) {
        this.repository = repository;
        this.providers = providers.stream().collect(Collectors.toMap(AiProvider::id, Function.identity()));
        this.cipher = cipher;
        this.urlValidator = urlValidator;
        this.audit = audit;
        this.bootstrapAnthropicKey = bootstrapAnthropicKey;
        this.bootstrapGeminiKey = bootstrapGeminiKey;
        this.defaultProvider = defaultProvider == null ? "NONE" : defaultProvider.trim().toUpperCase(Locale.ROOT);
    }

    @Transactional
    public AiConfiguration config(UUID orgId) {
        return repository.findById(orgId).orElseGet(() -> {
            AiConfiguration c = new AiConfiguration(orgId);
            if (!defaultProvider.equals("NONE") && providers.containsKey(defaultProvider)) {
                c.setProvider(defaultProvider, ProviderConfiguration.PRESETS.stream().filter(p -> p.id().equals(defaultProvider))
                        .map(ProviderConfiguration.Preset::defaultModel).findFirst().orElse(c.getModel()));
            }
            return repository.saveAndFlush(c);
        });
    }

    public Optional<AiProvider> provider(AiConfiguration c) {
        return Optional.ofNullable(providers.get(c.getProvider()));
    }

    /** Decrypted key, only for the provider adapter. */
    public Optional<String> apiKey(AiConfiguration c) {
        if (c.getApiKeyCiphertext() != null) return Optional.of(cipher.decrypt(c.getApiKeyCiphertext()));
        if ("ANTHROPIC".equals(c.getProvider()) && bootstrapAnthropicKey != null && !bootstrapAnthropicKey.isBlank()) {
            return Optional.of(bootstrapAnthropicKey);
        }
        if ("GEMINI".equals(c.getProvider()) && bootstrapGeminiKey != null && !bootstrapGeminiKey.isBlank()) {
            return Optional.of(bootstrapGeminiKey);
        }
        return Optional.empty();
    }

    public boolean modelAvailable(AiConfiguration c, AiFeature feature) {
        return c.isEnabled() && !"NONE".equals(c.getProvider()) && c.featureEnabled(feature)
                && providers.containsKey(c.getProvider()) && apiKey(c).isPresent();
    }

    public record ConfigView(String provider, String model, String baseUrl, boolean apiKeyConfigured, boolean enabled,
                             Map<String, Boolean> features, int maxOutputTokens, int dailyTokenBudget, int requestsPerMinutePerUser,
                             int timeoutMs, boolean allowEmployeeDataToProvider, int conversationRetentionDays, long version,
                             List<ProviderConfiguration.Preset> providers, boolean canManageProvider, boolean canManageFeatures) {}

    public ConfigView view(CurrentUser user, AiConfiguration c) {
        Map<String, Boolean> features = new LinkedHashMap<>();
        for (AiFeature f : AiFeature.values()) features.put(f.name(), c.featureEnabled(f));
        return new ConfigView(c.getProvider(), c.getModel(), c.getBaseUrl(), apiKey(c).isPresent(), c.isEnabled(), features,
                c.getMaxOutputTokens(), c.getDailyTokenBudget(), c.getRequestsPerMinutePerUser(), c.getTimeoutMs(),
                c.isAllowEmployeeDataToProvider(), c.getConversationRetentionDays(), c.getVersion(), ProviderConfiguration.PRESETS,
                user.has(Permissions.AI_PROVIDER_MANAGE), user.has(Permissions.AI_FEATURES_MANAGE));
    }

    public record ProviderUpdate(String provider, String model, String baseUrl, String apiKey, Boolean clearApiKey) {}

    public record FeatureUpdate(Boolean enabled, Map<String, Boolean> features, Integer maxOutputTokens, Integer dailyTokenBudget,
                                Integer requestsPerMinutePerUser, Integer timeoutMs, Boolean allowEmployeeDataToProvider,
                                Integer conversationRetentionDays) {}

    @Transactional
    public AiConfiguration updateProvider(CurrentUser user, ProviderUpdate u, long version) {
        if (!user.has(Permissions.AI_PROVIDER_MANAGE)) throw ApiException.forbidden("Configuring AI providers requires platform administration rights");
        AiConfiguration c = config(user.organizationId());
        if (c.getVersion() != version) throw ApiException.conflict("STALE_DATA", "AI settings were changed by someone else. Refresh and try again.");
        String provider = u.provider() == null ? c.getProvider() : u.provider().toUpperCase(Locale.ROOT);
        if (!provider.equals("NONE") && !providers.containsKey(provider)) throw ApiException.badRequest("UNKNOWN_PROVIDER", "Unsupported AI provider");
        String model = u.model() == null || u.model().isBlank()
                ? ProviderConfiguration.PRESETS.stream().filter(p -> p.id().equals(provider)).map(ProviderConfiguration.Preset::defaultModel).findFirst().orElse(c.getModel())
                : u.model().trim();
        if (!provider.equals("NONE") && (model.isBlank() || !model.matches("^[A-Za-z0-9._:/\\-]{1,100}$"))) {
            throw ApiException.badRequest("INVALID_MODEL", "Enter a valid model identifier");
        }
        String baseUrl = null;
        if (provider.equals("OPENAI_COMPATIBLE")) {
            if (u.baseUrl() == null || u.baseUrl().isBlank()) throw ApiException.badRequest("URL_REQUIRED", "A base URL is required for an OpenAI-compatible endpoint");
            urlValidator.validate(u.baseUrl());
            baseUrl = u.baseUrl().trim();
        }
        boolean providerChanged = !provider.equals(c.getProvider());
        c.setProvider(provider, model);
        c.setBaseUrl(baseUrl);
        if (Boolean.TRUE.equals(u.clearApiKey()) || (providerChanged && (u.apiKey() == null || u.apiKey().isBlank()))) {
            c.setApiKeyCiphertext(null);
        }
        if (u.apiKey() != null && !u.apiKey().isBlank()) {
            String key = u.apiKey().trim();
            if (key.length() < 10 || key.length() > 400 || key.chars().anyMatch(Character::isWhitespace)) {
                throw ApiException.badRequest("INVALID_API_KEY", "The API key format is not valid");
            }
            c.setApiKeyCiphertext(cipher.encrypt(key));
        }
        c.setUpdatedBy(user.userId());
        repository.saveAndFlush(c);
        audit.record(user, "ai.provider.updated", "ai_configuration", c.getOrganizationId(),
                Map.of("provider", provider, "model", model, "apiKeyChanged", u.apiKey() != null && !u.apiKey().isBlank(),
                        "apiKeyCleared", Boolean.TRUE.equals(u.clearApiKey())));
        return c;
    }

    @Transactional
    public AiConfiguration updateFeatures(CurrentUser user, FeatureUpdate u, long version) {
        if (!user.has(Permissions.AI_FEATURES_MANAGE)) throw ApiException.forbidden("You cannot change AI feature settings");
        AiConfiguration c = config(user.organizationId());
        if (c.getVersion() != version) throw ApiException.conflict("STALE_DATA", "AI settings were changed by someone else. Refresh and try again.");
        if (u.enabled() != null) c.setEnabled(u.enabled());
        if (u.features() != null) {
            Map<String, Boolean> f = new HashMap<>(c.getFeatures());
            u.features().forEach((k, v) -> {
                try {
                    f.put(AiFeature.valueOf(k).name(), Boolean.TRUE.equals(v));
                } catch (IllegalArgumentException e) {
                    throw ApiException.badRequest("UNKNOWN_FEATURE", "Unknown AI feature " + k);
                }
            });
            c.setFeatures(f);
        }
        c.setLimits(clamp(u.maxOutputTokens(), c.getMaxOutputTokens(), 256, 32_000),
                clamp(u.dailyTokenBudget(), c.getDailyTokenBudget(), 1_000, 50_000_000),
                clamp(u.requestsPerMinutePerUser(), c.getRequestsPerMinutePerUser(), 1, 120),
                clamp(u.timeoutMs(), c.getTimeoutMs(), 5_000, 300_000));
        c.setPrivacy(u.allowEmployeeDataToProvider() != null ? u.allowEmployeeDataToProvider() : c.isAllowEmployeeDataToProvider(),
                clamp(u.conversationRetentionDays(), c.getConversationRetentionDays(), 0, 365));
        c.setUpdatedBy(user.userId());
        repository.saveAndFlush(c);
        audit.record(user, "ai.features.updated", "ai_configuration", c.getOrganizationId(),
                Map.of("enabled", c.isEnabled(), "allowEmployeeData", c.isAllowEmployeeDataToProvider()));
        return c;
    }

    private static int clamp(Integer v, int current, int min, int max) {
        if (v == null) return current;
        if (v < min || v > max) throw ApiException.badRequest("INVALID_LIMIT", "Value must be between " + min + " and " + max);
        return v;
    }
}
