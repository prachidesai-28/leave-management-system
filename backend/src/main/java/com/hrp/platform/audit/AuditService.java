package com.hrp.platform.audit;

import com.hrp.platform.common.CorrelationIdFilter;
import com.hrp.platform.security.CurrentUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;

/**
 * Append-only audit trail. Callers must not put secrets or medical details in {@code details}.
 */
@Service
public class AuditService {

    public static final String USER = "USER";
    public static final String SYSTEM = "SYSTEM";
    public static final String AI_ASSISTED = "AI_ASSISTED";

    private final AuditLogRepository repository;
    private final Clock clock;

    public AuditService(AuditLogRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** Records within the caller's transaction so the audit entry commits/rolls back with the change. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(CurrentUser actor, String action, String resourceType, Object resourceId, Map<String, Object> details) {
        save(actor.organizationId(), actor.userId(), USER, action, resourceType, resourceId, details);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordAiAssisted(CurrentUser actor, String action, String resourceType, Object resourceId, Map<String, Object> details) {
        save(actor.organizationId(), actor.userId(), AI_ASSISTED, action, resourceType, resourceId, details);
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void recordSystem(UUID orgId, String action, String resourceType, Object resourceId, Map<String, Object> details) {
        save(orgId, null, SYSTEM, action, resourceType, resourceId, details);
    }

    /** Independent transaction: used for events that must be kept even if the surrounding operation fails (e.g. failed login). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordIndependent(UUID orgId, UUID actorUserId, String action, String resourceType, Object resourceId, Map<String, Object> details) {
        save(orgId, actorUserId, actorUserId == null ? SYSTEM : USER, action, resourceType, resourceId, details);
    }

    private void save(UUID orgId, UUID actorId, String actorType, String action, String resourceType, Object resourceId, Map<String, Object> details) {
        repository.save(new AuditLog(orgId, actorId, actorType, action, resourceType,
                resourceId == null ? null : resourceId.toString(), details == null ? Map.of() : details,
                CorrelationIdFilter.current(), clock.instant()));
    }
}
