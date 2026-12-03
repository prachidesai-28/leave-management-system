package com.hrp.hr.employees.service;

import com.hrp.hr.employees.EmployeesModule;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.employees.domain.Department;
import com.hrp.hr.employees.domain.DepartmentRepository;
import com.hrp.hr.employees.domain.EmployeeProfile;
import com.hrp.hr.employees.domain.EmployeeProfileRepository;
import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.events.EventPublisher;
import com.hrp.platform.security.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.*;

@Service
public class EmployeeService {

    private final EmployeeProfileRepository employees;
    private final DepartmentRepository departments;
    private final EmployeeDirectoryService directory;
    private final AppUserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder encoder;
    private final AuditService audit;
    private final EventPublisher events;
    private final Clock clock;

    public EmployeeService(EmployeeProfileRepository employees, DepartmentRepository departments, EmployeeDirectoryService directory,
                           AppUserRepository users, RefreshTokenRepository refreshTokens, PasswordEncoder encoder,
                           AuditService audit, EventPublisher events, Clock clock) {
        this.employees = employees;
        this.departments = departments;
        this.directory = directory;
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.encoder = encoder;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
    }

    public record EmployeeInput(String employeeCode, String firstName, String lastName, String email, String jobTitle,
                                UUID departmentId, UUID managerId, LocalDate joinDate, LocalDate exitDate,
                                String initialPassword, String gender, String location) {
        public EmployeeInput(String employeeCode, String firstName, String lastName, String email, String jobTitle,
                             UUID departmentId, UUID managerId, LocalDate joinDate, LocalDate exitDate,
                             String initialPassword, String gender) {
            this(employeeCode, firstName, lastName, email, jobTitle, departmentId, managerId, joinDate, exitDate, initialPassword, gender, null);
        }
    }

    private static String gender(String g) {
        if (g == null || g.isBlank()) return null;
        String v = g.trim().toUpperCase(java.util.Locale.ROOT);
        if (!Set.of("FEMALE", "MALE", "OTHER").contains(v)) throw ApiException.badRequest("INVALID_GENDER", "Gender must be FEMALE, MALE or OTHER");
        return v;
    }

    /** Visibility: self always; own HR department with employee.team.read; whole organization with employee.org.read. */
    @Transactional(readOnly = true)
    public EmployeeRef get(CurrentUser user, UUID id) {
        EmployeeRef ref = directory.find(user.organizationId(), id).orElseThrow(() -> ApiException.notFound("Employee"));
        if (!canView(user, ref.id())) throw ApiException.notFound("Employee");
        return ref;
    }

    public boolean canView(CurrentUser user, UUID employeeId) {
        if (employeeId.equals(user.employeeId())) return true;
        if (user.has(Permissions.EMPLOYEE_ORG_READ)) return true;
        return user.has(Permissions.EMPLOYEE_TEAM_READ) && team(user).stream().anyMatch(e -> e.id().equals(employeeId));
    }

    @Transactional(readOnly = true)
    public Page<EmployeeRef> search(CurrentUser user, UUID departmentId, String status, String q, int page, int size) {
        if (user.has(Permissions.EMPLOYEE_ORG_READ)) {
            Page<EmployeeProfile> p = employees.search(user.organizationId(), departmentId, status, q, PageRequest.of(page, size));
            List<EmployeeRef> refs = directory.toRefs(user.organizationId(), p.getContent());
            return new org.springframework.data.domain.PageImpl<>(refs, p.getPageable(), p.getTotalElements());
        }
        if (!user.has(Permissions.EMPLOYEE_TEAM_READ)) throw ApiException.forbidden("You cannot list employees");
        List<EmployeeRef> team = team(user).stream()
                .filter(e -> departmentId == null || departmentId.equals(e.departmentId()))
                .filter(e -> status == null || (status.equals("ACTIVE") == e.active()))
                .filter(e -> q == null || (e.fullName() + " " + e.employeeCode() + " " + e.email()).toLowerCase().contains(q.toLowerCase()))
                .sorted(Comparator.comparing(EmployeeRef::fullName)).toList();
        int from = Math.min(page * size, team.size());
        int to = Math.min(from + size, team.size());
        return new org.springframework.data.domain.PageImpl<>(team.subList(from, to), PageRequest.of(page, size), team.size());
    }

    @Transactional
    public EmployeeRef create(CurrentUser actor, EmployeeInput in) {
        CurrentUserProvider.require(actor, Permissions.EMPLOYEE_MANAGE);
        UUID org = actor.organizationId();
        if (employees.existsByOrganizationIdAndEmployeeCodeIgnoreCase(org, in.employeeCode().trim())) {
            throw ApiException.conflict("EMPLOYEE_CODE_TAKEN", "An employee with this code already exists");
        }
        validateRefs(org, in.departmentId(), in.managerId(), null);
        validateDates(in.joinDate(), in.exitDate());
        EmployeeProfile e = new EmployeeProfile(org, in.employeeCode().trim(), in.firstName().trim(), in.lastName().trim(),
                in.email().trim(), in.joinDate());
        e.setJobTitle(blankToNull(in.jobTitle()));
        e.setGender(gender(in.gender()));
        e.setWorkLocation(blankToNull(in.location()));
        e.setDepartmentId(in.departmentId());
        e.setManagerId(in.managerId());
        e.setExitDate(in.exitDate());
        if (in.initialPassword() != null && !in.initialPassword().isBlank()) {
            if (users.findByEmail(in.email().trim()).isPresent()) throw ApiException.conflict("EMAIL_TAKEN", "A login with this email already exists");
            AuthService.validatePasswordStrength(in.initialPassword());
            AppUser account = new AppUser(UUID.randomUUID(), org, in.email().trim(), encoder.encode(in.initialPassword()),
                    e.fullName());
            account.setRoles(new HashSet<>(Set.of("EMPLOYEE")));
            users.save(account);
            e.setUserId(account.getId());
        }
        employees.save(e);
        audit.record(actor, "employee.created", "employee", e.getId(),
                Map.of("employeeCode", e.getEmployeeCode(), "loginCreated", e.getUserId() != null));
        events.publish("employee.created", 1, EmployeesModule.ID, org, "employee", e.getId(), payload(e, null));
        return directory.find(org, e.getId()).orElseThrow();
    }

    @Transactional
    public EmployeeRef update(CurrentUser actor, UUID id, EmployeeInput in, long expectedVersion) {
        CurrentUserProvider.require(actor, Permissions.EMPLOYEE_MANAGE);
        UUID org = actor.organizationId();
        EmployeeProfile e = employees.findByIdAndOrganizationId(id, org).orElseThrow(() -> ApiException.notFound("Employee"));
        if (e.getVersion() != expectedVersion) throw ApiException.conflict("STALE_DATA", "This employee was changed by someone else. Refresh and try again.");
        if (!e.getEmployeeCode().equalsIgnoreCase(in.employeeCode().trim())
                && employees.existsByOrganizationIdAndEmployeeCodeIgnoreCase(org, in.employeeCode().trim())) {
            throw ApiException.conflict("EMPLOYEE_CODE_TAKEN", "An employee with this code already exists");
        }
        validateRefs(org, in.departmentId(), in.managerId(), id);
        validateDates(in.joinDate(), in.exitDate());
        UUID previousManager = e.getManagerId();
        e.setEmployeeCode(in.employeeCode().trim());
        e.setFirstName(in.firstName().trim());
        e.setLastName(in.lastName().trim());
        e.setEmail(in.email().trim());
        e.setJobTitle(blankToNull(in.jobTitle()));
        e.setGender(gender(in.gender()));
        e.setWorkLocation(blankToNull(in.location()));
        e.setDepartmentId(in.departmentId());
        e.setManagerId(in.managerId());
        e.setJoinDate(in.joinDate());
        e.setExitDate(in.exitDate());
        employees.save(e);
        boolean managerChanged = !Objects.equals(previousManager, in.managerId());
        Map<String, Object> details = new HashMap<>();
        details.put("managerChanged", managerChanged);
        if (managerChanged) {
            details.put("previousManagerId", String.valueOf(previousManager));
            details.put("newManagerId", String.valueOf(in.managerId()));
        }
        audit.record(actor, "employee.updated", "employee", id, details);
        events.publish("employee.updated", 1, EmployeesModule.ID, org, "employee", id, payload(e, managerChanged ? previousManager : null));
        return directory.find(org, id).orElseThrow();
    }

    /** Offboards an employee: marks inactive, sets exit date, disables login. Data is retained. */
    @Transactional
    public EmployeeRef deactivate(CurrentUser actor, UUID id, LocalDate exitDate) {
        CurrentUserProvider.require(actor, Permissions.EMPLOYEE_MANAGE);
        UUID org = actor.organizationId();
        EmployeeProfile e = employees.findByIdAndOrganizationId(id, org).orElseThrow(() -> ApiException.notFound("Employee"));
        if (id.equals(actor.employeeId())) throw ApiException.unprocessable("SELF_DEACTIVATION", "You cannot deactivate your own employee record");
        LocalDate exit = exitDate != null ? exitDate : LocalDate.now(clock);
        validateDates(e.getJoinDate(), exit);
        e.setExitDate(exit);
        e.setStatus("INACTIVE");
        employees.save(e);
        if (e.getUserId() != null) {
            users.findById(e.getUserId()).ifPresent(u -> {
                u.setStatus("DISABLED");
                users.save(u);
                refreshTokens.revokeAllForUser(u.getId(), clock.instant());
            });
        }
        long reports = employees.countByOrganizationIdAndManagerIdAndStatus(org, id, "ACTIVE");
        audit.record(actor, "employee.deactivated", "employee", id, Map.of("exitDate", exit.toString(), "activeDirectReports", reports));
        events.publish("employee.updated", 1, EmployeesModule.ID, org, "employee", id, payload(e, null));
        return directory.find(org, id).orElseThrow();
    }

    @Transactional
    public Department createDepartment(CurrentUser actor, String code, String name, UUID parentId) {
        CurrentUserProvider.require(actor, Permissions.EMPLOYEE_MANAGE);
        if (departments.existsByOrganizationIdAndCodeIgnoreCase(actor.organizationId(), code.trim())) {
            throw ApiException.conflict("DEPARTMENT_CODE_TAKEN", "A department with this code already exists");
        }
        if (parentId != null) departments.findByIdAndOrganizationId(parentId, actor.organizationId()).orElseThrow(() -> ApiException.notFound("Parent department"));
        Department d = new Department(actor.organizationId(), code.trim().toUpperCase(Locale.ROOT), name.trim());
        d.setParentId(parentId);
        departments.save(d);
        audit.record(actor, "department.created", "department", d.getId(), Map.of("code", d.getCode()));
        return d;
    }

    @Transactional
    public Department updateDepartment(CurrentUser actor, UUID id, String name, boolean active, long expectedVersion) {
        CurrentUserProvider.require(actor, Permissions.EMPLOYEE_MANAGE);
        Department d = departments.findByIdAndOrganizationId(id, actor.organizationId()).orElseThrow(() -> ApiException.notFound("Department"));
        if (d.getVersion() != expectedVersion) throw ApiException.conflict("STALE_DATA", "This department was changed by someone else.");
        d.setName(name.trim());
        d.setActive(active);
        departments.save(d);
        audit.record(actor, "department.updated", "department", id, Map.of("active", active));
        return d;
    }

    /** Department HR sees the department it is appointed to (plus itself). */
    private List<EmployeeRef> team(CurrentUser user) {
        List<EmployeeRef> out = new ArrayList<>(directory.hrDepartment(user.organizationId(), user.userId())
                .map(d -> directory.inDepartment(user.organizationId(), d)).orElse(List.of()));
        if (user.employeeId() != null && out.stream().noneMatch(e -> e.id().equals(user.employeeId()))) {
            directory.find(user.organizationId(), user.employeeId()).ifPresent(out::add);
        }
        return out;
    }

    private void validateRefs(UUID org, UUID departmentId, UUID managerId, UUID selfId) {
        if (departmentId != null) departments.findByIdAndOrganizationId(departmentId, org).orElseThrow(() -> ApiException.badRequest("INVALID_DEPARTMENT", "Department not found"));
        if (managerId != null) {
            EmployeeProfile mgr = employees.findByIdAndOrganizationId(managerId, org).orElseThrow(() -> ApiException.badRequest("INVALID_MANAGER", "Manager not found"));
            if (!mgr.isActive()) throw ApiException.unprocessable("INACTIVE_MANAGER", "The selected manager is inactive");
            if (selfId != null) {
                if (managerId.equals(selfId) || employees.reportingLineIds(org, selfId).contains(managerId)) {
                    throw ApiException.unprocessable("MANAGER_CYCLE", "This assignment would create a reporting cycle");
                }
            }
        }
    }

    private static void validateDates(LocalDate join, LocalDate exit) {
        if (join == null) throw ApiException.badRequest("JOIN_DATE_REQUIRED", "Join date is required");
        if (exit != null && exit.isBefore(join)) throw ApiException.badRequest("INVALID_EXIT_DATE", "Exit date cannot be before join date");
    }

    private static Map<String, Object> payload(EmployeeProfile e, UUID previousManagerId) {
        Map<String, Object> p = new HashMap<>();
        p.put("employeeId", e.getId().toString());
        p.put("status", e.getStatus());
        if (e.getDepartmentId() != null) p.put("departmentId", e.getDepartmentId().toString());
        if (e.getManagerId() != null) p.put("managerId", e.getManagerId().toString());
        if (previousManagerId != null) p.put("previousManagerId", previousManagerId.toString());
        if (e.getExitDate() != null) p.put("exitDate", e.getExitDate().toString());
        return p;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
