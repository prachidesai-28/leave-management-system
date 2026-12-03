package com.hrp.hr.leave.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EncashmentRequestRepository extends JpaRepository<EncashmentRequest, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from EncashmentRequest e where e.id = :id and e.organizationId = :orgId")
    Optional<EncashmentRequest> findForUpdate(UUID id, UUID orgId);

    List<EncashmentRequest> findByEmployeeIdOrderByCreatedAtDesc(UUID employeeId);

    List<EncashmentRequest> findByOrganizationIdAndStatusOrderByCreatedAt(UUID organizationId, EncashmentRequest.Status status);

    List<EncashmentRequest> findByEmployeeIdAndLeaveTypeIdAndLeaveYearAndStatusIn(UUID employeeId, UUID leaveTypeId, int leaveYear,
                                                                                  Collection<EncashmentRequest.Status> statuses);

    @Query("select e from EncashmentRequest e where e.organizationId = :orgId and e.status = 'APPROVED' and e.decidedAt >= :from and e.decidedAt < :to")
    List<EncashmentRequest> findApprovedBetween(UUID orgId, Instant from, Instant to);
}
