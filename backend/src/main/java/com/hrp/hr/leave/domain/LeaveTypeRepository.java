package com.hrp.hr.leave.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LeaveTypeRepository extends JpaRepository<LeaveType, UUID> {
    List<LeaveType> findByOrganizationIdOrderByCode(UUID organizationId);
    List<LeaveType> findByOrganizationIdAndActiveTrueOrderByCode(UUID organizationId);
    Optional<LeaveType> findByIdAndOrganizationId(UUID id, UUID organizationId);
    Optional<LeaveType> findByOrganizationIdAndCodeIgnoreCase(UUID organizationId, String code);
}
