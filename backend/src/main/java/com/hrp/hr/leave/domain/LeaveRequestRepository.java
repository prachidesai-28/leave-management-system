package com.hrp.hr.leave.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LeaveRequestRepository extends JpaRepository<LeaveRequest, UUID> {

    Optional<LeaveRequest> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<LeaveRequest> findByOrganizationIdAndCombinedGroupIdOrderByStartDate(UUID organizationId, UUID combinedGroupId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from LeaveRequest r where r.id = :id and r.organizationId = :orgId")
    Optional<LeaveRequest> findForUpdate(UUID id, UUID orgId);

    Optional<LeaveRequest> findByEmployeeIdAndIdempotencyKey(UUID employeeId, String idempotencyKey);

    @Query("""
            select r from LeaveRequest r where r.employeeId = :employeeId and r.status in :statuses
              and r.startDate <= :to and r.endDate >= :from""")
    List<LeaveRequest> findOverlapping(UUID employeeId, LocalDate from, LocalDate to, Collection<LeaveStatus> statuses);

    /** Organization-wide range query (caller filters by authorized employees). */
    @Query("""
            select r from LeaveRequest r where r.organizationId = :orgId and r.status in :statuses
              and r.startDate <= :to and r.endDate >= :from order by r.startDate""")
    List<LeaveRequest> findInRange(UUID orgId, Collection<LeaveStatus> statuses, LocalDate from, LocalDate to);

    @Query("""
            select r from LeaveRequest r where r.organizationId = :orgId and r.employeeId in :employeeIds and r.status in :statuses
              and r.startDate <= :to and r.endDate >= :from order by r.startDate""")
    List<LeaveRequest> findInRangeForEmployees(UUID orgId, Collection<UUID> employeeIds, Collection<LeaveStatus> statuses,
                                               LocalDate from, LocalDate to);

    @Query("""
            select r from LeaveRequest r where r.organizationId = :orgId
              and (:restrict = false or r.employeeId in :employeeIds)
              and r.status in :statuses
              and (:leaveTypeId is null or r.leaveTypeId = :leaveTypeId)
              and (:employeeId is null or r.employeeId = :employeeId)
              and r.startDate <= :to and r.endDate >= :from
            order by r.startDate desc, r.createdAt desc""")
    Page<LeaveRequest> search(UUID orgId, boolean restrict, Collection<UUID> employeeIds, Collection<LeaveStatus> statuses,
                              UUID leaveTypeId, UUID employeeId, LocalDate from, LocalDate to, Pageable pageable);

    Page<LeaveRequest> findByEmployeeIdAndOrganizationIdAndStatusInOrderByCreatedAtDesc(UUID employeeId, UUID organizationId,
                                                                                         Collection<LeaveStatus> statuses, Pageable pageable);

    List<LeaveRequest> findByOrganizationIdAndStatusOrderBySubmittedAtAsc(UUID organizationId, LeaveStatus status);

    @Query("""
            select r from LeaveRequest r where r.employeeId = :employeeId and r.leaveTypeId = :leaveTypeId
              and r.startDate = :start and r.endDate = :end and r.id <> :excludeId""")
    List<LeaveRequest> findSameDates(UUID employeeId, UUID leaveTypeId, LocalDate start, LocalDate end, UUID excludeId);
}
