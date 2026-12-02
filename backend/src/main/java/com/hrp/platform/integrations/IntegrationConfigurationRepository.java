package com.hrp.platform.integrations;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IntegrationConfigurationRepository extends JpaRepository<IntegrationConfiguration, UUID> {
    List<IntegrationConfiguration> findByOrganizationIdOrderByName(UUID organizationId);
    Optional<IntegrationConfiguration> findByIdAndOrganizationId(UUID id, UUID organizationId);
}
