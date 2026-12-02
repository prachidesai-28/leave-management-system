package com.hrp.hr.employees.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EmployeeProfileRepository extends JpaRepository<EmployeeProfile, UUID> {
    Optional<EmployeeProfile> findByIdAndOrganizationId(UUID id, UUID organizationId);
    Optional<EmployeeProfile> findByUserIdAndOrganizationId(UUID userId, UUID organizationId);
    List<EmployeeProfile> findByOrganizationIdAndManagerId(UUID organizationId, UUID managerId);
    List<EmployeeProfile> findByOrganizationIdAndStatus(UUID organizationId, String status);
    List<EmployeeProfile> findByOrganizationId(UUID organizationId);
    boolean existsByOrganizationIdAndEmployeeCodeIgnoreCase(UUID organizationId, String code);
    long countByOrganizationIdAndManagerIdAndStatus(UUID organizationId, UUID managerId, String status);

    @Query("""
            select e from EmployeeProfile e where e.organizationId = :orgId
              and (:departmentId is null or e.departmentId = :departmentId)
              and (:status is null or e.status = :status)
              and (:q is null or lower(concat(e.firstName, ' ', e.lastName, ' ', e.employeeCode, ' ', e.email)) like lower(concat('%', cast(:q as string), '%')))
            order by e.firstName, e.lastName""")
    Page<EmployeeProfile> search(UUID orgId, UUID departmentId, String status, String q, Pageable pageable);

    /** All direct and indirect reports of a manager (recursive). */
    @Query(value = """
            with recursive line as (
                select id from employee_profile where organization_id = :orgId and manager_id = :managerId
                union
                select e.id from employee_profile e join line l on e.manager_id = l.id where e.organization_id = :orgId
            ) select id from line""", nativeQuery = true)
    List<UUID> reportingLineIds(UUID orgId, UUID managerId);
}
