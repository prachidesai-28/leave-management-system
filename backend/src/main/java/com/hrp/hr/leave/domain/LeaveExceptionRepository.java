package com.hrp.hr.leave.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LeaveExceptionRepository extends JpaRepository<LeaveException, UUID> {

    Optional<LeaveException> findByDedupeKey(String dedupeKey);

    Optional<LeaveException> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<LeaveException> findByOrganizationIdAndStatusIn(UUID organizationId, Collection<LeaveException.Status> statuses);

    @Query("""
            select e from LeaveException e where e.organizationId = :orgId and e.status in :statuses
              and (:type is null or e.type = :type)
            order by e.detectedAt desc limit 500""")
    List<LeaveException> search(UUID orgId, Collection<LeaveException.Status> statuses, String type);
}
