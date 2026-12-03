package com.hrp.hr.employees.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.domain.Department;
import com.hrp.hr.employees.domain.DepartmentRepository;
import com.hrp.hr.employees.domain.EmployeeProfile;
import com.hrp.hr.employees.domain.EmployeeProfileRepository;
import com.hrp.platform.security.IdentityClaimsContributor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class EmployeeDirectoryService implements EmployeeDirectory, IdentityClaimsContributor {

    private static final String ACTIVE_HR = "select a.user_id, a.department_id from hr_department_assignment a "
            + "join user_role r on r.user_id = a.user_id and r.role_code = 'HR_ADMIN' "
            + "join app_user u on u.id = a.user_id and u.status = 'ACTIVE' where a.organization_id = ?";

    private final EmployeeProfileRepository employees;
    private final DepartmentRepository departments;
    private final JdbcTemplate jdbc;

    public EmployeeDirectoryService(EmployeeProfileRepository employees, DepartmentRepository departments, JdbcTemplate jdbc) {
        this.employees = employees;
        this.departments = departments;
        this.jdbc = jdbc;
    }

    @Override
    public Optional<UUID> employeeIdForUser(UUID organizationId, UUID userId) {
        return employees.findByUserIdAndOrganizationId(userId, organizationId).map(EmployeeProfile::getId);
    }

    @Override
    public Optional<EmployeeRef> find(UUID orgId, UUID employeeId) {
        return employees.findByIdAndOrganizationId(employeeId, orgId).map(e -> toRefs(orgId, List.of(e)).get(0));
    }

    @Override
    public Optional<EmployeeRef> findByUser(UUID orgId, UUID userId) {
        return employees.findByUserIdAndOrganizationId(userId, orgId).map(e -> toRefs(orgId, List.of(e)).get(0));
    }

    @Override
    public List<EmployeeRef> all(UUID orgId, boolean activeOnly) {
        List<EmployeeProfile> list = activeOnly ? employees.findByOrganizationIdAndStatus(orgId, "ACTIVE") : employees.findByOrganizationId(orgId);
        return toRefs(orgId, list);
    }

    @Override
    public Map<UUID, EmployeeRef> byIds(UUID orgId, Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        List<EmployeeProfile> list = employees.findAllById(new HashSet<>(ids)).stream()
                .filter(e -> e.getOrganizationId().equals(orgId)).toList();
        return toRefs(orgId, list).stream().collect(Collectors.toMap(EmployeeRef::id, Function.identity()));
    }

    @Override
    public List<EmployeeRef> directReports(UUID orgId, UUID managerEmployeeId) {
        return toRefs(orgId, employees.findByOrganizationIdAndManagerId(orgId, managerEmployeeId));
    }

    @Override
    public List<EmployeeRef> reportingLine(UUID orgId, UUID managerEmployeeId) {
        List<UUID> ids = employees.reportingLineIds(orgId, managerEmployeeId);
        return new ArrayList<>(byIds(orgId, ids).values());
    }

    @Override
    public List<DepartmentRef> departments(UUID orgId) {
        return departments.findByOrganizationIdOrderByName(orgId).stream()
                .map(d -> new DepartmentRef(d.getId(), d.getCode(), d.getName(), d.isActive())).toList();
    }

    @Override
    public List<String> locations(UUID orgId) {
        return employees.findByOrganizationId(orgId).stream().map(EmployeeProfile::getWorkLocation)
                .filter(java.util.Objects::nonNull).map(String::trim).filter(l -> !l.isEmpty())
                .collect(java.util.stream.Collectors.toCollection(() -> new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER)))
                .stream().toList();
    }

    @Override
    public List<EmployeeRef> inDepartment(UUID orgId, UUID departmentId) {
        return toRefs(orgId, employees.findByOrganizationIdAndStatus(orgId, "ACTIVE").stream()
                .filter(e -> departmentId.equals(e.getDepartmentId())).toList());
    }

    @Override
    public Optional<UUID> hrDepartment(UUID orgId, UUID userId) {
        return jdbc.query(ACTIVE_HR + " and a.user_id = ?", (rs, i) -> rs.getObject(2, UUID.class), orgId, userId).stream().findFirst();
    }

    @Override
    public List<UUID> hrUserIds(UUID orgId, UUID departmentId) {
        return jdbc.query(ACTIVE_HR + " and a.department_id = ?", (rs, i) -> rs.getObject(1, UUID.class), orgId, departmentId);
    }

    @Override
    public Set<UUID> allHrUserIds(UUID orgId) {
        return new HashSet<>(jdbc.query(ACTIVE_HR, (rs, i) -> rs.getObject(1, UUID.class), orgId));
    }

    List<EmployeeRef> toRefs(UUID orgId, List<EmployeeProfile> list) {
        if (list.isEmpty()) return List.of();
        Map<UUID, String> deptNames = departments.findByOrganizationIdOrderByName(orgId).stream()
                .collect(Collectors.toMap(Department::getId, Department::getName));
        Set<UUID> managerIds = list.stream().map(EmployeeProfile::getManagerId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, String> managerNames = employees.findAllById(managerIds).stream()
                .collect(Collectors.toMap(EmployeeProfile::getId, EmployeeProfile::fullName));
        return list.stream().map(e -> new EmployeeRef(e.getId(), e.getOrganizationId(), e.getUserId(), e.getEmployeeCode(),
                e.fullName(), e.getEmail(), e.getJobTitle(), e.getDepartmentId(), deptNames.get(e.getDepartmentId()),
                e.getManagerId(), managerNames.get(e.getManagerId()), e.getJoinDate(), e.getExitDate(), e.isActive(), e.getGender(), e.getWorkLocation())).toList();
    }
}
