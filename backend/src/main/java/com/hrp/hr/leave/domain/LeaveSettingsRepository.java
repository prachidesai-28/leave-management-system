package com.hrp.hr.leave.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface LeaveSettingsRepository extends JpaRepository<LeaveSettings, UUID> {
}
