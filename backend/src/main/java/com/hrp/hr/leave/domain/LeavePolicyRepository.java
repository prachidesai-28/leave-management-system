package com.hrp.hr.leave.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LeavePolicyRepository extends JpaRepository<LeavePolicy, UUID> {

    List<LeavePolicy> findByLeaveTypeIdOrderByVersionNoDesc(UUID leaveTypeId);

    Optional<LeavePolicy> findFirstByLeaveTypeIdOrderByVersionNoDesc(UUID leaveTypeId);

    @Query("""
            select p from LeavePolicy p where p.leaveTypeId = :leaveTypeId and p.effectiveFrom <= :date
              and (p.effectiveTo is null or p.effectiveTo >= :date) order by p.versionNo desc""")
    List<LeavePolicy> findEffective(UUID leaveTypeId, LocalDate date);

    @Query("""
            select p from LeavePolicy p where p.leaveTypeId = :leaveTypeId and p.effectiveFrom <= :to
              and (p.effectiveTo is null or p.effectiveTo >= :from) order by p.effectiveFrom""")
    List<LeavePolicy> findOverlapping(UUID leaveTypeId, LocalDate from, LocalDate to);
}
