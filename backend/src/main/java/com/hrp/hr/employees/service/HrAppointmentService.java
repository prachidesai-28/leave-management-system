package com.hrp.hr.employees.service;

import com.hrp.hr.employees.domain.Department;
import com.hrp.hr.employees.domain.DepartmentRepository;
import com.hrp.hr.employees.domain.EmployeeProfile;
import com.hrp.hr.employees.domain.EmployeeProfileRepository;
import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.security.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * Super Admin appoints department HR: gives an employee an HR login (email + password) scoped to
 * one department, or removes the appointment. HR accounts never manage other HR accounts.
 */
@Service
public class HrAppointmentService {

    public static final String HR_ROLE = "HR_ADMIN";

    private final EmployeeProfileRepository employees;
    private final DepartmentRepository departments;
    private final AppUserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder encoder;
    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final Clock clock;

    public HrAppointmentService(EmployeeProfileRepository employees, DepartmentRepository departments, AppUserRepository users,
                                RefreshTokenRepository refreshTokens, PasswordEncoder encoder, JdbcTemplate jdbc, AuditService audit, Clock clock) {
        this.employees = employees;
        this.departments = departments;
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.encoder = encoder;
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    public record Appointment(UUID userId, UUID employeeId, String employeeCode, String fullName, String loginEmail,
                              UUID departmentId, String departmentName, String accountStatus, Instant lastLoginAt, Instant assignedAt) {}

    /** @param loginEmail sign-in id for a new login; defaults to the employee's email. Ignored when a login already exists.
     *  @param password required when the employee has no login yet; when given for an existing login it resets the password. */
    public record AppointInput(UUID employeeId, UUID departmentId, String loginEmail, String password) {}

    @Transactional(readOnly = true)
    public List<Appointment> list(CurrentUser actor) {
        CurrentUserProvider.require(actor, Permissions.PLATFORM_USERS_MANAGE);
        return jdbc.query("""
                select a.user_id, e.id, e.employee_code, e.first_name || ' ' || e.last_name, u.email, a.department_id, d.name,
                       u.status, u.last_login_at, a.assigned_at
                from hr_department_assignment a
                join app_user u on u.id = a.user_id
                join user_role r on r.user_id = a.user_id and r.role_code = 'HR_ADMIN'
                join department d on d.id = a.department_id
                left join employee_profile e on e.user_id = a.user_id
                where a.organization_id = ?
                order by d.name, 4""",
                (rs, i) -> new Appointment(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getObject(6, UUID.class), rs.getString(7), rs.getString(8),
                        ts(rs.getTimestamp(9)), ts(rs.getTimestamp(10))),
                actor.organizationId());
    }

    @Transactional
    public Appointment appoint(CurrentUser actor, AppointInput in) {
        CurrentUserProvider.require(actor, Permissions.PLATFORM_USERS_MANAGE);
        UUID org = actor.organizationId();
        EmployeeProfile e = employees.findByIdAndOrganizationId(in.employeeId(), org).orElseThrow(() -> ApiException.notFound("Employee"));
        if (!e.isActive()) throw ApiException.unprocessable("INACTIVE_EMPLOYEE", "Only active employees can be appointed as HR");
        Department d = departments.findByIdAndOrganizationId(in.departmentId(), org)
                .orElseThrow(() -> ApiException.badRequest("INVALID_DEPARTMENT", "Department not found"));
        if (!d.isActive()) throw ApiException.unprocessable("INACTIVE_DEPARTMENT", "The selected department is inactive");
        String password = in.password() == null || in.password().isBlank() ? null : in.password();

        AppUser account;
        boolean created = false;
        if (e.getUserId() == null) {
            if (password == null) throw ApiException.badRequest("PASSWORD_REQUIRED", "This employee has no login yet: set a password for their HR account");
            String email = (in.loginEmail() == null || in.loginEmail().isBlank() ? e.getEmail() : in.loginEmail()).trim();
            if (users.findByEmail(email.toLowerCase()).isPresent()) throw ApiException.conflict("EMAIL_TAKEN", "A login with this email already exists");
            AuthService.validatePasswordStrength(password);
            account = new AppUser(UUID.randomUUID(), org, email, encoder.encode(password), e.fullName());
            account.setRoles(Set.of("EMPLOYEE", HR_ROLE));
            users.save(account);
            e.setUserId(account.getId());
            employees.save(e);
            created = true;
        } else {
            account = users.findById(e.getUserId()).filter(u -> u.getOrganizationId().equals(org))
                    .orElseThrow(() -> ApiException.notFound("User"));
            Set<String> roles = new HashSet<>(account.getRoles());
            roles.add(HR_ROLE);
            account.setRoles(roles);
            if (password != null) {
                AuthService.validatePasswordStrength(password);
                account.setPasswordHash(encoder.encode(password));
            }
            if (!account.isActive()) account.setStatus("ACTIVE");
            users.save(account);
        }
        // The assignment is written with plain SQL: flush pending JPA inserts (new login, new department) first.
        users.flush();
        departments.flush();
        employees.flush();
        jdbc.update("""
                insert into hr_department_assignment (user_id, organization_id, department_id, assigned_at, assigned_by)
                values (?, ?, ?, ?, ?)
                on conflict (user_id) do update set department_id = excluded.department_id,
                    assigned_at = excluded.assigned_at, assigned_by = excluded.assigned_by""",
                account.getId(), org, d.getId(), java.sql.Timestamp.from(clock.instant()), actor.userId());
        // New permissions take effect on next sign-in; end current sessions so that happens now.
        refreshTokens.revokeAllForUser(account.getId(), clock.instant());
        audit.record(actor, "hr.appointed", "user", account.getId(), Map.of("employeeId", e.getId().toString(),
                "departmentId", d.getId().toString(), "loginCreated", created, "passwordSet", password != null));
        return list(actor).stream().filter(a -> a.userId().equals(account.getId())).findFirst().orElseThrow();
    }

    @Transactional
    public void remove(CurrentUser actor, UUID userId) {
        CurrentUserProvider.require(actor, Permissions.PLATFORM_USERS_MANAGE);
        AppUser account = users.findByIdAndOrganizationId(userId, actor.organizationId()).orElseThrow(() -> ApiException.notFound("User"));
        Set<String> roles = new HashSet<>(account.getRoles());
        if (!roles.remove(HR_ROLE)) throw ApiException.notFound("HR appointment");
        if (roles.isEmpty()) roles.add("EMPLOYEE");
        account.setRoles(roles);
        users.save(account);
        jdbc.update("delete from hr_department_assignment where user_id = ? and organization_id = ?", userId, actor.organizationId());
        refreshTokens.revokeAllForUser(userId, clock.instant());
        audit.record(actor, "hr.removed", "user", userId, Map.of());
    }

    private static Instant ts(java.sql.Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
