package com.hrp.hr.leave.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CompOffRequestRepository extends JpaRepository<CompOffRequest, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CompOffRequest c where c.id = :id and c.organizationId = :orgId")
    Optional<CompOffRequest> findForUpdate(UUID id, UUID orgId);

    List<CompOffRequest> findByEmployeeIdOrderByWorkDateDesc(UUID employeeId);

    List<CompOffRequest> findByOrganizationIdAndStatusOrderByCreatedAt(UUID organizationId, CompOffRequest.Status status);

    boolean existsByEmployeeIdAndWorkDateAndStatusIn(UUID employeeId, LocalDate workDate, Collection<CompOffRequest.Status> statuses);

    @Query("select c from CompOffRequest c where c.organizationId = :orgId and c.status = 'APPROVED' and c.expired = false and c.expiresOn < :today")
    List<CompOffRequest> findDueForExpiry(UUID orgId, LocalDate today);
}
