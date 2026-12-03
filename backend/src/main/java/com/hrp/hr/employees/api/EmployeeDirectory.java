package com.hrp.hr.employees.api;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Public, read-only contract of the hr.employees module. Other modules (hr.leave, future attendance or
 * payroll) use this interface and never the employee tables or repositories directly.
 * Every method is organization-scoped.
 */
public interface EmployeeDirectory {

    record EmployeeRef(UUID id, UUID organizationId, UUID userId, String employeeCode, String fullName, String email,
                       String jobTitle, UUID departmentId, String departmentName, UUID managerId, String managerName,
                       LocalDate joinDate, LocalDate exitDate, boolean active, String gender, String location) {

        /** Employed (by dates and status) on the given date. */
        public boolean employedOn(LocalDate date) {
            return active && !date.isBefore(joinDate) && (exitDate == null || !date.isAfter(exitDate));
        }
    }

    record DepartmentRef(UUID id, String code, String name, boolean active) {}

    Optional<EmployeeRef> find(UUID orgId, UUID employeeId);

    Optional<EmployeeRef> findByUser(UUID orgId, UUID userId);

    List<EmployeeRef> all(UUID orgId, boolean activeOnly);

    Map<UUID, EmployeeRef> byIds(UUID orgId, Collection<UUID> ids);

    List<EmployeeRef> directReports(UUID orgId, UUID managerEmployeeId);

    /** Direct and indirect reports. */
    List<EmployeeRef> reportingLine(UUID orgId, UUID managerEmployeeId);

    List<DepartmentRef> departments(UUID orgId);

    /** Distinct work locations recorded on employees, sorted. */
    List<String> locations(UUID orgId);

    /** Active employees of one department. */
    List<EmployeeRef> inDepartment(UUID orgId, UUID departmentId);

    /** Department an HR account is appointed to (only while it still holds the HR role). */
    Optional<UUID> hrDepartment(UUID orgId, UUID userId);

    /** HR accounts appointed to a department. */
    List<UUID> hrUserIds(UUID orgId, UUID departmentId);

    /** User ids of every appointed HR account in the organization. */
    Set<UUID> allHrUserIds(UUID orgId);
}
