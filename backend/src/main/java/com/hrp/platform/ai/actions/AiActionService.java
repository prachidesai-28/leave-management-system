package com.hrp.platform.ai.actions;

import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Preview-and-confirm workflow for AI-prepared actions. */
@Service
public class AiActionService {

    public static final int BULK_THRESHOLD = 10;
    private static final Duration TTL = Duration.ofMinutes(30);

    private final AiActionProposalRepository proposals;
    private final Map<String, AiActionHandler> handlers;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    public AiActionService(AiActionProposalRepository proposals, List<AiActionHandler> handlers, AuditService audit,
                           PlatformTransactionManager txManager, Clock clock) {
        this.proposals = proposals;
        this.handlers = handlers.stream().collect(Collectors.toMap(AiActionHandler::actionType, Function.identity()));
        this.audit = audit;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    public record ProposalView(UUID id, String actionType, String title, Map<String, Object> preview, int affectedCount,
                               boolean requiresBulkConfirmation, String status, Instant expiresAt, String confirmationPhrase,
                               Map<String, Object> result, String error, Instant createdAt) {
        public static ProposalView of(AiActionProposal p) {
            return new ProposalView(p.getId(), p.getActionType(), p.getTitle(), p.getPreview(), p.getAffectedCount(),
                    p.isRequiresBulkConfirmation(), p.getStatus().name(), p.getExpiresAt(), p.confirmationPhrase(),
                    p.getResult(), p.getError(), p.getCreatedAt());
        }
    }

    /** Validates and stores a proposal. The proposer needs the action's permission, so the AI cannot prepare what the user could not do. */
    @Transactional
    public AiActionProposal propose(CurrentUser user, String actionType, Map<String, Object> payload) {
        AiActionHandler h = handler(actionType);
        CurrentUserProvider.require(user, h.requiredPermission());
        AiActionHandler.Prepared prepared = h.prepare(user, payload);
        Instant now = clock.instant();
        AiActionProposal p = new AiActionProposal(user.organizationId(), user.userId(), actionType, prepared.title(), payload,
                prepared.preview(), prepared.affectedCount(), prepared.affectedCount() > BULK_THRESHOLD, h.requiredPermission(),
                now, now.plus(TTL));
        proposals.save(p);
        audit.recordAiAssisted(user, "ai.action.proposed", "ai_action", p.getId(), Map.of("actionType", actionType, "affected", prepared.affectedCount()));
        return p;
    }

    /**
     * Executes a proposal after explicit human confirmation. Re-validates permissions and the payload,
     * runs the normal service in one transaction, and records the outcome. Success is reported only
     * after the transaction commits.
     */
    public AiActionProposal confirm(CurrentUser user, UUID id, String confirmationPhrase) {
        try {
            return tx.execute(s -> {
                AiActionProposal p = proposals.findForUpdate(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Proposal"));
                checkConfirmable(user, p, confirmationPhrase);
                AiActionHandler h = handler(p.getActionType());
                h.prepare(user, p.getPayload());
                Map<String, Object> result = h.execute(user, p.getPayload());
                p.decide(AiActionProposal.Status.EXECUTED, user.userId(), clock.instant(), result, null);
                proposals.save(p);
                audit.recordAiAssisted(user, "ai.action.executed", "ai_action", p.getId(), Map.of("actionType", p.getActionType()));
                return p;
            });
        } catch (ApiException e) {
            if (e.getStatus().is4xxClientError() && !"NOT_FOUND".equals(e.getCode()) && !"FORBIDDEN".equals(e.getCode())
                    && !"CONFIRMATION_REQUIRED".equals(e.getCode()) && !"PROPOSAL_CLOSED".equals(e.getCode())) {
                markFailed(user, id, e.getMessage());
            }
            throw e;
        }
    }

    @Transactional
    public AiActionProposal reject(CurrentUser user, UUID id) {
        AiActionProposal p = proposals.findForUpdate(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Proposal"));
        if (!p.getProposedBy().equals(user.userId()) && !user.has(p.getRequiredPermission())) throw ApiException.notFound("Proposal");
        if (p.getStatus() != AiActionProposal.Status.PROPOSED) throw ApiException.conflict("PROPOSAL_CLOSED", "This proposal is already " + p.getStatus().name().toLowerCase());
        p.decide(AiActionProposal.Status.REJECTED, user.userId(), clock.instant(), null, null);
        proposals.save(p);
        audit.recordAiAssisted(user, "ai.action.rejected", "ai_action", id, Map.of("actionType", p.getActionType()));
        return p;
    }

    @Transactional(readOnly = true)
    public List<AiActionProposal> list(CurrentUser user) {
        if (user.has(Permissions.AI_USAGE_READ)) return proposals.findTop50ByOrganizationIdOrderByCreatedAtDesc(user.organizationId());
        return proposals.findTop50ByOrganizationIdAndProposedByOrderByCreatedAtDesc(user.organizationId(), user.userId());
    }

    @Transactional(readOnly = true)
    public Optional<AiActionProposal> find(UUID orgId, UUID id) {
        return proposals.findById(id).filter(p -> p.getOrganizationId().equals(orgId));
    }

    private void checkConfirmable(CurrentUser user, AiActionProposal p, String phrase) {
        if (!user.has(Permissions.AI_ACTION_CONFIRM) || !user.has(p.getRequiredPermission())) {
            throw ApiException.forbidden("You are not authorized to confirm this action");
        }
        if (p.getStatus() != AiActionProposal.Status.PROPOSED) {
            throw ApiException.conflict("PROPOSAL_CLOSED", "This proposal is already " + p.getStatus().name().toLowerCase());
        }
        if (clock.instant().isAfter(p.getExpiresAt())) {
            p.decide(AiActionProposal.Status.EXPIRED, null, clock.instant(), null, "Expired before confirmation");
            proposals.save(p);
            throw ApiException.conflict("PROPOSAL_EXPIRED", "This proposal expired. Ask the assistant to prepare it again.");
        }
        if (p.isRequiresBulkConfirmation() && !Objects.equals(p.confirmationPhrase(), phrase == null ? null : phrase.trim())) {
            throw ApiException.badRequest("CONFIRMATION_REQUIRED", "Type " + p.confirmationPhrase() + " to confirm this bulk operation");
        }
    }

    private void markFailed(CurrentUser user, UUID id, String message) {
        tx.executeWithoutResult(s -> proposals.findForUpdate(id, user.organizationId()).ifPresent(p -> {
            if (p.getStatus() == AiActionProposal.Status.PROPOSED) {
                p.decide(AiActionProposal.Status.FAILED, user.userId(), clock.instant(), null, message);
                proposals.save(p);
                audit.recordAiAssisted(user, "ai.action.failed", "ai_action", id, Map.of("error", message));
            }
        }));
    }

    private AiActionHandler handler(String type) {
        AiActionHandler h = handlers.get(type);
        if (h == null) throw ApiException.badRequest("UNKNOWN_ACTION", "Unknown action type");
        return h;
    }
}
