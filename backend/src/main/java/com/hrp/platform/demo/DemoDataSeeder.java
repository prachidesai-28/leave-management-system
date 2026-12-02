package com.hrp.platform.demo;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.domain.Department;
import com.hrp.hr.employees.domain.DepartmentRepository;
import com.hrp.hr.employees.domain.EmployeeProfile;
import com.hrp.hr.employees.domain.EmployeeProfileRepository;
import com.hrp.hr.employees.service.HrAppointmentService;
import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.hr.leave.service.LeaveConfigService;
import com.hrp.hr.leave.service.LeaveExceptionService;
import com.hrp.hr.leave.service.LeaveRequestService;
import com.hrp.hr.leave.service.PolicyDocumentService;
import com.hrp.platform.org.Organization;
import com.hrp.platform.org.OrganizationRepository;
import com.hrp.platform.security.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;

/**
 * Seeds a demonstration organization (only when hrp.demo.seed=true and the database is empty).
 * Leave requests are created through the real services so ledgers, audit and events are consistent.
 */
@Component
public class DemoDataSeeder {

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

    private final boolean enabled;
    private final String password;
    private final OrganizationRepository orgs;
    private final AppUserRepository users;
    private final DepartmentRepository departments;
    private final EmployeeProfileRepository employees;
    private final LeaveConfigService config;
    private final LeaveRequestService requests;
    private final PolicyDocumentService policyDocs;
    private final LeaveExceptionService exceptions;
    private final CalendarService calendars;
    private final RolePermissionService permissions;
    private final EmployeeDirectory directory;
    private final PasswordEncoder encoder;
    private final LeaveTypeRepository leaveTypes;
    private final HrAppointmentService hrAppointments;
    private final TransactionTemplate tx;

    public DemoDataSeeder(@Value("${hrp.demo.seed:false}") boolean enabled, @Value("${hrp.demo.password:}") String password,
                          OrganizationRepository orgs, AppUserRepository users, DepartmentRepository departments,
                          EmployeeProfileRepository employees, LeaveConfigService config, LeaveRequestService requests,
                          PolicyDocumentService policyDocs, LeaveExceptionService exceptions, CalendarService calendars,
                          RolePermissionService permissions, EmployeeDirectory directory, PasswordEncoder encoder,
                          LeaveTypeRepository leaveTypes, HrAppointmentService hrAppointments, PlatformTransactionManager txManager) {
        this.leaveTypes = leaveTypes;
        this.hrAppointments = hrAppointments;
        this.enabled = enabled;
        this.password = password;
        this.orgs = orgs;
        this.users = users;
        this.departments = departments;
        this.employees = employees;
        this.config = config;
        this.requests = requests;
        this.policyDocs = policyDocs;
        this.exceptions = exceptions;
        this.calendars = calendars;
        this.permissions = permissions;
        this.directory = directory;
        this.encoder = encoder;
        this.tx = new TransactionTemplate(txManager);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void seed() {
        if (!enabled) return;
        if (orgs.count() > 0) return;
        if (password == null || password.length() < 10) {
            log.warn("Demo seed skipped: hrp.demo.password (DEMO_PASSWORD) must be at least 10 characters");
            return;
        }
        log.warn("Seeding DEMO data (hrp.demo.seed=true). Never enable this in production.");
        UUID orgId = tx.execute(s -> seedOrganization());
        seedRequests(orgId);
        tx.executeWithoutResult(s -> exceptions.detect(orgId));
        log.warn("Demo data ready. Sign in as employee@acme.test, hr@acme.test (Engineering HR) or admin@acme.test (Super Admin)");
    }

    private final Map<String, UUID> employeeIds = new HashMap<>();
    private final Map<String, AppUser> accounts = new HashMap<>();

    private UUID seedOrganization() {
        Organization org = orgs.save(new Organization(UUID.randomUUID(), "Acme Corporation", "acme", "Asia/Kolkata"));
        UUID o = org.getId();
        Department eng = departments.save(new Department(o, "ENG", "Engineering"));
        Department ops = departments.save(new Department(o, "OPS", "Operations"));
        Department hr = departments.save(new Department(o, "HR", "People & HR"));
        Department sales = departments.save(new Department(o, "SALES", "Sales"));

        LocalDate join = LocalDate.of(2023, 4, 1);
        // code, first, last, email, title, dept, managerCode, roles
        person(o, "E001", "Priya", "Sharma", "hr@acme.test", "HR Business Partner", hr, null, join, "EMPLOYEE");
        person(o, "E002", "Arjun", "Mehta", "arjun@acme.test", "Engineering Manager", eng, null, join, "EMPLOYEE");
        person(o, "E003", "Neha", "Kapoor", "employee@acme.test", "Software Engineer", eng, "E002", join, "EMPLOYEE");
        person(o, "E004", "Rahul", "Verma", "rahul@acme.test", "Software Engineer", eng, "E002", join, "EMPLOYEE");
        person(o, "E005", "Ananya", "Iyer", "ananya@acme.test", "QA Engineer", eng, "E002", join, "EMPLOYEE");
        person(o, "E006", "Vikram", "Singh", "vikram@acme.test", "Platform Engineer", eng, "E002", LocalDate.of(2026, 6, 20), "EMPLOYEE");
        person(o, "E007", "Kavya", "Nair", "ops.hr@acme.test", "Operations HR Partner", ops, null, join, "EMPLOYEE");
        person(o, "E008", "Rohan", "Das", "rohan@acme.test", "Operations Analyst", ops, "E007", join, "EMPLOYEE");
        person(o, "E009", "Sneha", "Pillai", "sneha@acme.test", "Support Specialist", ops, "E007", join, "EMPLOYEE");
        person(o, "E010", "Aditya", "Rao", "aditya@acme.test", "Account Executive", sales, null, join, "EMPLOYEE");
        person(o, "E011", "Meera", "Joshi", "meera@acme.test", "Sales Associate", sales, "E010", join, "EMPLOYEE");
        // Super Admin: no employee profile; controls policies, AI settings, HR appointments and HR leave.
        AppUser admin = new AppUser(UUID.randomUUID(), o, "admin@acme.test", encoder.encode(password), "Super Admin");
        admin.setRoles(Set.of("PLATFORM_ADMIN"));
        users.save(admin);
        accounts.put("ADMIN", admin);

        CurrentUser hrUser = principal(o, "ADMIN");
        // Department HR: Priya looks after Engineering, Kavya after Operations.
        hrAppointments.appoint(hrUser, new HrAppointmentService.AppointInput(employeeIds.get("E001"), eng.getId(), null, null));
        hrAppointments.appoint(hrUser, new HrAppointmentService.AppointInput(employeeIds.get("E007"), ops.getId(), null, null));
        LeaveType cl = config.createType(hrUser, new LeaveConfigService.LeaveTypeInput("CL", "Casual Leave",
                "Short planned or unplanned personal time off.", "#6366f1", true, false, true));
        LeaveType sl = config.createType(hrUser, new LeaveConfigService.LeaveTypeInput("SL", "Sick Leave",
                "Leave for illness or medical care.", "#f43f5e", true, true, true));
        LeaveType el = config.createType(hrUser, new LeaveConfigService.LeaveTypeInput("EL", "Earned Leave",
                "Planned vacation that accrues monthly and can be carried forward.", "#10b981", true, false, true));
        LeaveType ml = config.createType(hrUser, new LeaveConfigService.LeaveTypeInput("ML", "Maternity Leave",
                "Paid leave before and after childbirth: 26 weeks (130 working days) a year.", "#ec4899", false, false, true));
        LocalDate from = LocalDate.of(2023, 1, 1);
        config.createPolicyVersion(hrUser, cl.getId(), from, new LeavePolicy.Rules(new BigDecimal("12"), AccrualMethod.UPFRONT, true,
                BigDecimal.ZERO, null, true, false, new BigDecimal("3"), 1, null, true, false, false, "No carry-forward."));
        config.createPolicyVersion(hrUser, sl.getId(), from, new LeavePolicy.Rules(new BigDecimal("10"), AccrualMethod.UPFRONT, true,
                BigDecimal.ZERO, null, true, false, null, 0, new BigDecimal("2"), true, false, true, "Certificate required beyond 2 days."));
        config.createPolicyVersion(hrUser, ml.getId(), from, new LeavePolicy.Rules(new BigDecimal("130"), AccrualMethod.UPFRONT, false,
                BigDecimal.ZERO, null, true, false, null, 0, null, true, false, false, "26 weeks (130 working days) per year; no carry-forward."));
        config.createPolicyVersion(hrUser, el.getId(), from, new LeavePolicy.Rules(new BigDecimal("18"), AccrualMethod.MONTHLY, true,
                new BigDecimal("15"), 3, true, false, new BigDecimal("20"), 7, null, true, false, false, "Accrues 1.5 days per month."));

        for (int year : List.of(2026, 2027)) {
            Map<String, String> hol = year == 2026
                    ? new TreeMap<>(Map.of("01-26", "Republic Day", "03-04", "Holi", "08-15", "Independence Day", "10-02", "Gandhi Jayanti",
                    "11-09", "Diwali", "12-25", "Christmas"))
                    : new TreeMap<>(Map.of("01-26", "Republic Day", "03-22", "Holi", "08-15", "Independence Day"));
            hol.forEach((md, name) -> config.addHoliday(hrUser, LocalDate.parse(year + "-" + md), name, false));
        }
        config.updateWorkingCalendar(hrUser, EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), "Asia/Kolkata", org.getVersion());
        config.upsertStaffingRule(hrUser, null, null, new BigDecimal("34"), null, true);
        config.upsertStaffingRule(hrUser, null, eng.getId(), new BigDecimal("40"), 2, true);

        policyDocs.publish(hrUser, policyDocs.create(hrUser, "Leave Policy", "2026.1", LocalDate.of(2026, 1, 1), POLICY).getId());
        return o;
    }

    private void seedRequests(UUID orgId) {
        LocalDate today = calendars.today(orgId);
        LocalDate nextMonday = today.plusDays(8 - today.getDayOfWeek().getValue());
        UUID cl = typeId(orgId, "CL"), sl = typeId(orgId, "SL"), el = typeId(orgId, "EL");
        CurrentUser manager = principal(orgId, "E001");
        CurrentUser opsLead = principal(orgId, "E007");

        safe(() -> {
            LeaveRequest r = submit(orgId, "E003", el, nextMonday.plusDays(7), nextMonday.plusDays(9), "Family trip");
            requests.approve(manager, r.getId(), r.getVersion(), "Enjoy!");
        });
        safe(() -> submit(orgId, "E003", cl, nextMonday.plusDays(2), nextMonday.plusDays(2), DayPortion.FIRST_HALF, "Bank appointment"));
        safe(() -> {
            LeaveRequest r = submit(orgId, "E004", el, nextMonday.plusDays(7), nextMonday.plusDays(8), "Wedding in the family");
            requests.approve(manager, r.getId(), r.getVersion(), null);
        });
        safe(() -> submit(orgId, "E005", el, nextMonday.plusDays(8), nextMonday.plusDays(9), "Vacation"));
        safe(() -> {
            LeaveRequest r = submit(orgId, "E004", sl, today.minusDays(6), today.minusDays(6), "Fever");
            requests.approve(manager, r.getId(), r.getVersion(), "Get well soon");
        });
        safe(() -> submit(orgId, "E005", sl, today.minusDays(3), today.minusDays(1), "Medical procedure"));
        safe(() -> {
            LeaveRequest r = submit(orgId, "E008", cl, nextMonday, nextMonday, "Personal errand");
            requests.reject(opsLead, r.getId(), r.getVersion(), "Quarter-end close; please pick another day");
        });
        safe(() -> {
            LeaveRequest r = submit(orgId, "E009", el, nextMonday.plusDays(14), nextMonday.plusDays(18), "Trip home");
            requests.approve(opsLead, r.getId(), r.getVersion(), null);
        });
        safe(() -> submit(orgId, "E011", cl, nextMonday.plusDays(3), nextMonday.plusDays(3), "Moving house"));
        safe(() -> submit(orgId, "E002", el, nextMonday.plusDays(21), nextMonday.plusDays(23), "Conference + rest"));
        // HR leave goes to the Super Admin.
        safe(() -> submit(orgId, "E001", cl, nextMonday.plusDays(4), nextMonday.plusDays(4), "Personal work"));
    }

    private LeaveRequest submit(UUID orgId, String code, UUID type, LocalDate start, LocalDate end, String reason) {
        return submit(orgId, code, type, start, end, DayPortion.FULL, reason);
    }

    private LeaveRequest submit(UUID orgId, String code, UUID type, LocalDate start, LocalDate end, DayPortion portion, String reason) {
        return requests.submit(principal(orgId, code), new LeaveRequestService.RequestInput(type, start, end, portion, portion, reason),
                "seed-" + code + "-" + start);
    }

    private void safe(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            log.info("Demo request skipped: {}", e.getMessage());
        }
    }

    private UUID typeId(UUID orgId, String code) {
        return tx.execute(s -> leaveTypes.findByOrganizationIdAndCodeIgnoreCase(orgId, code).orElseThrow().getId());
    }

    private void person(UUID org, String code, String first, String last, String email, String title, Department dept,
                        String managerCode, LocalDate join, String... roles) {
        AppUser u = new AppUser(UUID.randomUUID(), org, email, encoder.encode(password), first + " " + last);
        u.setRoles(new HashSet<>(Arrays.asList(roles)));
        users.save(u);
        accounts.put(code, u);
        EmployeeProfile e = new EmployeeProfile(org, code, first, last, email, join);
        e.setJobTitle(title);
        e.setDepartmentId(dept.getId());
        if (managerCode != null) e.setManagerId(employeeIds.get(managerCode));
        e.setUserId(u.getId());
        employees.save(e);
        employeeIds.put(code, e.getId());
    }

    private CurrentUser principal(UUID org, String code) {
        AppUser u = accounts.get(code);
        Set<String> roles = Set.copyOf(users.findById(u.getId()).orElse(u).getRoles());
        return new CurrentUser(u.getId(), org, employeeIds.get(code), u.getEmail(), u.getDisplayName(),
                roles, permissions.permissionsFor(roles));
    }

    static final String POLICY = """
            # Leave Policy

            ## Purpose and scope
            This policy applies to all employees of Acme Corporation. It describes Casual Leave (CL), Sick Leave (SL) and Earned Leave (EL). The leave year runs from 1 January to 31 December.

            ## Working days and holidays
            Leave is charged only for working days (Monday to Friday). Weekends and published public holidays that fall inside a leave request are not charged. Half-day leave (first half or second half) is charged as 0.5 days.

            ## Casual Leave
            Employees receive 12 days of Casual Leave per year, credited on 1 January. Employees who join during the year receive a prorated allocation. Casual Leave requires one day of notice and at most 3 days can be taken in one request. Unused Casual Leave lapses at the end of the year and is not carried forward.

            ## Sick Leave
            Employees receive 10 days of Sick Leave per year. Sick Leave may be requested for past dates within the last 60 days. A medical certificate is required when a request is longer than 2 days. Medical details are visible only to the employee and authorised HR staff.

            ## Earned Leave
            Earned Leave accrues at 1.5 days per month (18 days per year), credited at the start of each month in which the employee is employed on the 15th. Requests require 7 days of notice and may not exceed 20 working days at a time. Up to 15 unused days carry forward to the next year; carried-forward days that are not used by 31 March expire.

            ## Applying and approvals
            Requests are submitted through the Leave Management System and approved by the HR of the employee's department. Leave requested by HR staff is approved by a Super Admin. If a department has no HR, a Super Admin approves. Days are reserved from the balance while a request is pending. Nobody can approve their own request.

            ## Cancellation
            Pending requests can be cancelled at any time. Approved leave can be cancelled by the employee before it starts; the days are returned to the balance. Approved leave that has already started can only be changed by HR.

            ## Questions
            Questions not answered by this policy should be raised with the HR team.
            """;
}
