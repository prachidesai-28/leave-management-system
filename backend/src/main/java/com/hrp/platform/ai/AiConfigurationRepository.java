package com.hrp.platform.ai;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AiConfigurationRepository extends JpaRepository<AiConfiguration, UUID> {
}
