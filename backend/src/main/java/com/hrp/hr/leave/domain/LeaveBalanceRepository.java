package com.hrp.hr.leave.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LeaveBalanceRepository extends JpaRepository<LeaveBalance, UUID> {

    @Modifying
    @Query(value = """
            insert into leave_balance (id, organization_id, employee_id, leave_type_id, balance_year)
            values (:id, :orgId, :employeeId, :leaveTypeId, :year)
            on conflict (employee_id, leave_type_id, balance_year) do nothing""", nativeQuery = true)
    int insertIfAbsent(UUID id, UUID orgId, UUID employeeId, UUID leaveTypeId, int year);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from LeaveBalance b where b.employeeId = :employeeId and b.leaveTypeId = :leaveTypeId and b.year = :year")
    Optional<LeaveBalance> findForUpdate(UUID employeeId, UUID leaveTypeId, int year);

    Optional<LeaveBalance> findByEmployeeIdAndLeaveTypeIdAndYear(UUID employeeId, UUID leaveTypeId, int year);

    List<LeaveBalance> findByEmployeeIdAndYear(UUID employeeId, int year);

    List<LeaveBalance> findByOrganizationIdAndYear(UUID organizationId, int year);
}
