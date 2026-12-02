package com.hrp.platform.audit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.UUID;

public interface AuditLogRepository extends JpaRepository<AuditLog, UUID> {

    @Query("""
            select a from AuditLog a where a.organizationId = :orgId
              and (:action is null or a.action like concat(cast(:action as string), '%'))
              and (:resourceType is null or a.resourceType = :resourceType)
              and (:resourceId is null or a.resourceId = :resourceId)
              and (:actorType is null or a.actorType = :actorType)
              and a.createdAt >= :from and a.createdAt < :to
            order by a.createdAt desc""")
    Page<AuditLog> search(UUID orgId, String action, String resourceType, String resourceId, String actorType,
                          Instant from, Instant to, Pageable pageable);
}
