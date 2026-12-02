package com.hrp.support;

import com.hrp.hr.employees.domain.Department;
import com.hrp.hr.employees.domain.DepartmentRepository;
import com.hrp.hr.employees.domain.EmployeeProfile;
import com.hrp.hr.employees.domain.EmployeeProfileRepository;
import com.hrp.hr.leave.domain.AccrualMethod;
import com.hrp.hr.leave.domain.LeavePolicy;
import com.hrp.hr.leave.domain.LeaveType;
import com.hrp.hr.leave.service.LeaveConfigService;
import com.hrp.platform.org.Organization;
import com.hrp.platform.org.OrganizationRepository;
import com.hrp.platform.security.AppUser;
import com.hrp.platform.security.AppUserRepository;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.RolePermissionService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;

/**
 * Builds an isolated organization per test ("world"): every test gets its own org, so tests never
 * interfere and cross-organization isolation can be exercised directly.
 */
@Component
public class Fixtures {

    public static final String PASSWORD = "Fixture@12345";

    private final OrganizationRepository orgs;
    private final AppUserRepository users;
    private final DepartmentRepository departments;
    private final EmployeeProfileRepository employees;
    private final LeaveConfigService config;
    private final RolePermissionService permissions;
    private final PasswordEncoder encoder;
    private final TransactionTemplate tx;
    private final JdbcTemplate jdbc;
    private String passwordHash;

    public Fixtures(OrganizationRepository orgs, AppUserRepository users, DepartmentRepository departments, EmployeeProfileRepository employees,
                    LeaveConfigService config, RolePermissionService permissions, PasswordEncoder encoder, PlatformTransactionManager txManager,
                    JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.orgs = orgs;
        this.users = users;
        this.departments = departments;
        this.employees = employees;
        this.config = config;
        this.permissions = permissions;
        this.encoder = encoder;
        this.tx = new TransactionTemplate(txManager);
    }

    public static final class World {
        public UUID orgId;
        public UUID engDept, opsDept;
        public final Map<String, String> emails = new HashMap<>();
        public final Map<String, UUID> employeeIds = new HashMap<>();
        public final Map<String, UUID> userIds = new HashMap<>();
        public final Map<String, CurrentUser> principals = new HashMap<>();
        public UUID cl, sl, el, ml;

        public String email(String key) { return emails.get(key); }
        public UUID emp(String key) { return employeeIds.get(key); }
        public CurrentUser user(String key) { return principals.get(key); }
    }

    /**
     * Keys: hr (Super Admin with an employee profile, ops), mgr (Engineering HR; e1 and e2 also report to them),
     * e1, e2 (engineering), opsMgr (Operations HR), ops1, admin (Super Admin, no employee profile).
     */
    public World world() {
        if (passwordHash == null) passwordHash = encoder.encode(PASSWORD);
        World w = new World();
        String tag = UUID.randomUUID().toString().substring(0, 8);
        tx.executeWithoutResult(s -> {
            Organization org = orgs.save(new Organization(UUID.randomUUID(), "Org " + tag, "org-" + tag, "Asia/Kolkata"));
            w.orgId = org.getId();
            Department eng = departments.save(new Department(w.orgId, "ENG", "Engineering"));
            Department ops = departments.save(new Department(w.orgId, "OPS", "Operations"));
            w.engDept = eng.getId();
            w.opsDept = ops.getId();
            LocalDate join = LocalDate.of(2024, 1, 1);
            person(w, tag, "hr", "Hana", "Admin", ops, null, join, "EMPLOYEE", "PLATFORM_ADMIN");
            person(w, tag, "mgr", "Mona", "Manager", eng, null, join, "EMPLOYEE", "HR_ADMIN");
            person(w, tag, "e1", "Eli", "One", eng, "mgr", join, "EMPLOYEE");
            person(w, tag, "e2", "Eva", "Two", eng, "mgr", join, "EMPLOYEE");
            person(w, tag, "opsMgr", "Omar", "Ops", ops, null, join, "EMPLOYEE", "HR_ADMIN");
            person(w, tag, "ops1", "Olga", "Ops", ops, "opsMgr", join, "EMPLOYEE");
            appointHr(w, "mgr", eng);
            appointHr(w, "opsMgr", ops);
            AppUser admin = new AppUser(UUID.randomUUID(), w.orgId, "admin-" + tag + "@test.local", passwordHash, "Plat Admin");
            admin.setRoles(Set.of("PLATFORM_ADMIN"));
            users.save(admin);
            w.emails.put("admin", admin.getEmail());
            w.userIds.put("admin", admin.getId());
            w.principals.put("admin", new CurrentUser(admin.getId(), w.orgId, null, admin.getEmail(), "Plat Admin", Set.of("PLATFORM_ADMIN"),
                    permissions.permissionsFor(Set.of("PLATFORM_ADMIN"))));

            CurrentUser hr = w.user("hr");
            LeaveType cl = config.createType(hr, new LeaveConfigService.LeaveTypeInput("CL", "Casual Leave", null, "#6366f1", true, false, true));
            LeaveType sl = config.createType(hr, new LeaveConfigService.LeaveTypeInput("SL", "Sick Leave", null, "#f43f5e", true, true, true));
            LeaveType el = config.createType(hr, new LeaveConfigService.LeaveTypeInput("EL", "Earned Leave", null, "#10b981", true, false, true));
            w.cl = cl.getId();
            w.sl = sl.getId();
            w.el = el.getId();
            LeaveType ml = config.createType(hr, new LeaveConfigService.LeaveTypeInput("ML", "Maternity Leave", null, "#ec4899", false, false, true));
            w.ml = ml.getId();
            LocalDate from = LocalDate.of(2023, 1, 1);
            config.createPolicyVersion(hr, cl.getId(), from, new LeavePolicy.Rules(new BigDecimal("12"), AccrualMethod.UPFRONT, true,
                    BigDecimal.ZERO, null, true, false, new BigDecimal("3"), 1, null, true, false, false, null));
            config.createPolicyVersion(hr, sl.getId(), from, new LeavePolicy.Rules(new BigDecimal("10"), AccrualMethod.UPFRONT, true,
                    BigDecimal.ZERO, null, true, false, null, 0, new BigDecimal("2"), true, false, true, null));
            config.createPolicyVersion(hr, el.getId(), from, new LeavePolicy.Rules(new BigDecimal("18"), AccrualMethod.MONTHLY, true,
                    new BigDecimal("15"), 3, true, false, new BigDecimal("20"), 7, null, true, false, false, null));
            config.createPolicyVersion(hr, ml.getId(), from, new LeavePolicy.Rules(new BigDecimal("130"), AccrualMethod.UPFRONT, false,
                    BigDecimal.ZERO, null, true, false, null, 0, null, true, false, false, null));
            config.addHoliday(hr, LocalDate.of(2026, 11, 9), "Diwali", false);
            config.addHoliday(hr, LocalDate.of(2026, 12, 25), "Christmas", false);
            config.updateWorkingCalendar(hr, EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), "Asia/Kolkata", org.getVersion());
        });
        return w;
    }

    private void appointHr(World w, String key, Department dept) {
        users.flush();
        departments.flush();
        jdbc.update("insert into hr_department_assignment (user_id, organization_id, department_id) values (?, ?, ?)",
                w.userIds.get(key), w.orgId, dept.getId());
    }

    private void person(World w, String tag, String key, String first, String last, Department dept, String managerKey, LocalDate join, String... roles) {
        String email = key.toLowerCase() + "-" + tag + "@test.local";
        AppUser u = new AppUser(UUID.randomUUID(), w.orgId, email, passwordHash, first + " " + last);
        u.setRoles(new HashSet<>(Arrays.asList(roles)));
        users.save(u);
        EmployeeProfile e = new EmployeeProfile(w.orgId, key.toUpperCase() + "-" + tag, first, last, email, join);
        e.setDepartmentId(dept.getId());
        e.setUserId(u.getId());
        if (managerKey != null) e.setManagerId(w.emp(managerKey));
        employees.save(e);
        w.emails.put(key, email);
        w.employeeIds.put(key, e.getId());
        w.userIds.put(key, u.getId());
        Set<String> r = Set.copyOf(u.getRoles());
        w.principals.put(key, new CurrentUser(u.getId(), w.orgId, e.getId(), email, first + " " + last, r, permissions.permissionsFor(r)));
    }
}
