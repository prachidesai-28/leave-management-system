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

public interface WorkRequestRepository extends JpaRepository<WorkRequest, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from WorkRequest w where w.id = :id and w.organizationId = :orgId")
    Optional<WorkRequest> findForUpdate(UUID id, UUID orgId);

    List<WorkRequest> findByEmployeeIdOrderByStartDateDesc(UUID employeeId);

    List<WorkRequest> findByOrganizationIdAndStatusOrderByCreatedAt(UUID organizationId, WorkRequest.Status status);

    @Query("""
            select w from WorkRequest w where w.employeeId = :employeeId and w.status in :statuses
            and w.startDate <= :to and w.endDate >= :from""")
    List<WorkRequest> findOverlapping(UUID employeeId, LocalDate from, LocalDate to, Collection<WorkRequest.Status> statuses);

    @Query("""
            select w from WorkRequest w where w.organizationId = :orgId and w.employeeId in :employeeIds and w.status in :statuses
            and w.startDate <= :to and w.endDate >= :from order by w.startDate""")
    List<WorkRequest> findInRangeForEmployees(UUID orgId, Collection<UUID> employeeIds, Collection<WorkRequest.Status> statuses,
                                              LocalDate from, LocalDate to);
}
