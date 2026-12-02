package com.hrp.hr.leave.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StaffingRuleRepository extends JpaRepository<StaffingRule, UUID> {
    List<StaffingRule> findByOrganizationId(UUID organizationId);
    Optional<StaffingRule> findByIdAndOrganizationId(UUID id, UUID organizationId);
}
