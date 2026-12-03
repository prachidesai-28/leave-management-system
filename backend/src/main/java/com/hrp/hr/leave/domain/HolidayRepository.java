package com.hrp.hr.leave.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface HolidayRepository extends JpaRepository<Holiday, UUID> {
    List<Holiday> findByOrganizationIdAndDateBetweenOrderByDate(UUID organizationId, LocalDate from, LocalDate to);
    Optional<Holiday> findByIdAndOrganizationId(UUID id, UUID organizationId);
    boolean existsByOrganizationIdAndDate(UUID organizationId, LocalDate date);
    List<Holiday> findByOrganizationIdAndDate(UUID organizationId, LocalDate date);
}
