package com.hrp.platform.ai;

import com.hrp.platform.ai.actions.AiActionService;
import com.hrp.platform.ai.provider.AiProvider;
import com.hrp.platform.ai.provider.ProviderException;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/ai")
public class AiController {

    private final AiOrchestrator orchestrator;
    private final ConversationService conversations;
    private final AiActionService actions;
    private final AiConfigService configs;
    private final AiUsageService usage;
    private final CurrentUserProvider users;

    public AiController(AiOrchestrator orchestrator, ConversationService conversations, AiActionService actions,
                        AiConfigService configs, AiUsageService usage, CurrentUserProvider users) {
        this.orchestrator = orchestrator;
        this.conversations = conversations;
        this.actions = actions;
        this.configs = configs;
        this.usage = usage;
        this.users = users;
    }

    public record ChatRequest(@NotBlank @Size(max = 2000) String message, UUID conversationId) {}

    public record ConfirmRequest(@Size(max = 40) String confirmationPhrase) {}

    public record Status(boolean modelAvailable, String provider, String model, boolean enabled) {}

    @PostMapping("/chat")
    public AiOrchestrator.ChatResponse chat(@Valid @RequestBody ChatRequest body) {
        return orchestrator.chat(users.get(), body.message(), body.conversationId());
    }

    @GetMapping("/status")
    public Status status() {
        CurrentUser user = users.require(Permissions.AI_ASSISTANT_USE);
        AiConfiguration c = configs.config(user.organizationId());
        return new Status(configs.modelAvailable(c, AiFeature.COPILOT), c.getProvider(), c.getModel(), c.isEnabled());
    }

    @GetMapping("/conversations")
    public List<ConversationService.ConversationSummary> conversations() {
        return conversations.list(users.require(Permissions.AI_ASSISTANT_USE));
    }

    @GetMapping("/conversations/{id}")
    public List<ConversationService.Message> conversation(@PathVariable UUID id) {
        return conversations.messages(users.require(Permissions.AI_ASSISTANT_USE), id);
    }

    @DeleteMapping("/conversations/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteConversation(@PathVariable UUID id) {
        conversations.delete(users.require(Permissions.AI_ASSISTANT_USE), id);
    }

    // ------------------------------------------------------------ actions

    @GetMapping("/actions")
    public List<AiActionService.ProposalView> proposals() {
        return actions.list(users.get()).stream().map(AiActionService.ProposalView::of).toList();
    }

    @PostMapping("/actions/{id}/confirm")
    public AiActionService.ProposalView confirm(@PathVariable UUID id, @Valid @RequestBody(required = false) ConfirmRequest body) {
        return AiActionService.ProposalView.of(actions.confirm(users.get(), id, body == null ? null : body.confirmationPhrase()));
    }

    @PostMapping("/actions/{id}/reject")
    public AiActionService.ProposalView reject(@PathVariable UUID id) {
        return AiActionService.ProposalView.of(actions.reject(users.get(), id));
    }

    // ------------------------------------------------------------ administration

    public record ProviderRequest(@Size(max = 40) String provider, @Size(max = 100) String model, @Size(max = 500) String baseUrl,
                                  @Size(max = 400) String apiKey, Boolean clearApiKey, long version) {}

    public record FeatureRequest(Boolean enabled, Map<String, Boolean> features, Integer maxOutputTokens, Integer dailyTokenBudget,
                                 Integer requestsPerMinutePerUser, Integer timeoutMs, Boolean allowEmployeeDataToProvider,
                                 Integer conversationRetentionDays, long version) {}

    public record TestResult(boolean success, String message, long latencyMs) {}

    @GetMapping("/config")
    public AiConfigService.ConfigView config() {
        CurrentUser user = users.get();
        if (!user.hasAny(Permissions.AI_FEATURES_MANAGE, Permissions.AI_PROVIDER_MANAGE, Permissions.AI_USAGE_READ)) {
            throw ApiException.forbidden("You cannot view AI settings");
        }
        return configs.view(user, configs.config(user.organizationId()));
    }

    @PutMapping("/config/provider")
    public AiConfigService.ConfigView updateProvider(@Valid @RequestBody ProviderRequest body) {
        CurrentUser user = users.get();
        return configs.view(user, configs.updateProvider(user, new AiConfigService.ProviderUpdate(body.provider(), body.model(),
                body.baseUrl(), body.apiKey(), body.clearApiKey()), body.version()));
    }

    @PutMapping("/config/features")
    public AiConfigService.ConfigView updateFeatures(@Valid @RequestBody FeatureRequest body) {
        CurrentUser user = users.get();
        return configs.view(user, configs.updateFeatures(user, new AiConfigService.FeatureUpdate(body.enabled(), body.features(),
                body.maxOutputTokens(), body.dailyTokenBudget(), body.requestsPerMinutePerUser(), body.timeoutMs(),
                body.allowEmployeeDataToProvider(), body.conversationRetentionDays()), body.version()));
    }

    /** Health check: sends a tiny prompt with no data to verify the key, model and network path. */
    @PostMapping("/config/test")
    public TestResult test() {
        CurrentUser user = users.require(Permissions.AI_PROVIDER_MANAGE);
        AiConfiguration c = configs.config(user.organizationId());
        if ("NONE".equals(c.getProvider())) return new TestResult(false, "No provider selected", 0);
        if (configs.apiKey(c).isEmpty()) return new TestResult(false, "No API key has been entered", 0);
        long start = System.currentTimeMillis();
        try {
            AiProvider.Turn t = configs.provider(c).orElseThrow().start(new AiProvider.SessionSpec(configs.apiKey(c).get(), c.getModel(),
                    c.getBaseUrl(), "Reply with the single word OK.", List.of(), 256, Duration.ofMillis(c.getTimeoutMs()))).sendUser("Health check");
            long ms = System.currentTimeMillis() - start;
            usage.record(user, AiFeature.COPILOT, c.getProvider(), c.getModel(), t.inputTokens(), t.outputTokens(), ms, "OK", List.of("health_check"), null);
            return new TestResult(true, "Connected to " + c.getProvider() + " (" + c.getModel() + ")", ms);
        } catch (ProviderException e) {
            long ms = System.currentTimeMillis() - start;
            usage.record(user, AiFeature.COPILOT, c.getProvider(), c.getModel(), 0, 0, ms, "ERROR", List.of("health_check"), e.kind().name());
            String message = e.getMessage();
            if (e.kind() == ProviderException.Kind.NOT_FOUND) {
                message += " — the model \"" + c.getModel() + "\" is not available for this key. Use \"Load models\" to pick one that is.";
            }
            return new TestResult(false, message, ms);
        }
    }

    /** Models the saved key can use, fetched live from the provider (key never leaves the server). */
    @GetMapping("/config/models")
    public ModelList models() {
        CurrentUser user = users.require(Permissions.AI_PROVIDER_MANAGE);
        AiConfiguration c = configs.config(user.organizationId());
        if ("NONE".equals(c.getProvider())) return new ModelList(false, List.of(), "No provider selected");
        if (configs.apiKey(c).isEmpty()) return new ModelList(false, List.of(), "Save an API key first");
        try {
            List<String> models = configs.provider(c).orElseThrow().listModels(configs.apiKey(c).get(), c.getBaseUrl(), Duration.ofMillis(c.getTimeoutMs()));
            return models.isEmpty() ? new ModelList(false, List.of(), "This provider does not list models; enter the model name from its documentation")
                    : new ModelList(true, models.stream().sorted().toList(), models.size() + " models available");
        } catch (ProviderException e) {
            return new ModelList(false, List.of(), e.getMessage());
        }
    }

    public record ModelList(boolean success, List<String> models, String message) {}

    @GetMapping("/usage")
    public AiUsageService.UsageStats usage(@RequestParam(defaultValue = "14") int days) {
        CurrentUser user = users.require(Permissions.AI_USAGE_READ);
        return usage.stats(user.organizationId(), configs.config(user.organizationId()), Math.max(1, Math.min(days, 90)));
    }
}
