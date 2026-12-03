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
    private final com.hrp.hr.leave.service.ApprovalRouting routing;
    private final com.hrp.hr.leave.service.CompOffService compOff;
    private final com.hrp.hr.leave.service.EncashmentService encashment;
    private final com.hrp.hr.leave.service.WorkRequestService work;

    public DemoDataSeeder(@Value("${hrp.demo.seed:false}") boolean enabled, @Value("${hrp.demo.password:}") String password,
                          OrganizationRepository orgs, AppUserRepository users, DepartmentRepository departments,
                          EmployeeProfileRepository employees, LeaveConfigService config, LeaveRequestService requests,
                          PolicyDocumentService policyDocs, LeaveExceptionService exceptions, CalendarService calendars,
                          RolePermissionService permissions, EmployeeDirectory directory, PasswordEncoder encoder,
                          LeaveTypeRepository leaveTypes, HrAppointmentService hrAppointments, PlatformTransactionManager txManager,
                          com.hrp.hr.leave.service.ApprovalRouting routing, com.hrp.hr.leave.service.CompOffService compOff,
                          com.hrp.hr.leave.service.EncashmentService encashment, com.hrp.hr.leave.service.WorkRequestService work) {
        this.routing = routing;
        this.compOff = compOff;
        this.encashment = encashment;
        this.work = work;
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
        // New requests go to the reporting manager, then department HR; 10+ days also need a Super Admin.
        // Set after the sample requests, which keep the single-step chain they were submitted with.
        tx.executeWithoutResult(s -> routing.replaceSteps(principal(orgId, "ADMIN"), List.of(
                new com.hrp.hr.leave.service.ApprovalRouting.Step(1, com.hrp.hr.leave.service.ApprovalRouting.Approver.REPORTING_MANAGER, null),
                new com.hrp.hr.leave.service.ApprovalRouting.Step(2, com.hrp.hr.leave.service.ApprovalRouting.Approver.DEPARTMENT_HR, null),
                new com.hrp.hr.leave.service.ApprovalRouting.Step(3, com.hrp.hr.leave.service.ApprovalRouting.Approver.SUPER_ADMIN, new BigDecimal("10")))));
        // Neha worked last Saturday and claims comp-off; Arjun (her manager) or Priya (Engineering HR) decides it.
        tx.executeWithoutResult(s -> {
            LocalDate saturday = calendars.today(orgId).with(java.time.temporal.TemporalAdjusters.previous(java.time.DayOfWeek.SATURDAY));
            compOff.request(principal(orgId, "E003"), saturday, BigDecimal.ONE, "Production release support over the weekend");
        });
        // Earned Leave can be encashed (up to 10 days a year, keeping 5); WFH is capped at 8 days a month.
        tx.executeWithoutResult(s -> {
            CurrentUser admin = principal(orgId, "ADMIN");
            encashment.updateRule(admin, typeId(orgId, "EL"), true, new BigDecimal("10"), new BigDecimal("5"));
            work.updatePolicy(admin, 8);
        });
        LocalDate monday = calendars.today(orgId).plusDays(8 - calendars.today(orgId).getDayOfWeek().getValue());
        safe(() -> tx.executeWithoutResult(s -> work.request(principal(orgId, "E003"), com.hrp.hr.leave.domain.WorkRequest.Kind.WFH,
                monday, monday.plusDays(1), null, "Writing the release notes and test plan")));
        safe(() -> tx.executeWithoutResult(s -> {
            var w = work.request(principal(orgId, "E004"), com.hrp.hr.leave.domain.WorkRequest.Kind.ON_DUTY, monday.plusDays(3), monday.plusDays(3),
                    "Client office, Whitefield", "On-site integration workshop");
            work.decide(principal(orgId, "E001"), w.getId(), true, null, w.getVersion());
        }));
        safe(() -> tx.executeWithoutResult(s -> encashment.request(principal(orgId, "E002"), typeId(orgId, "EL"), new BigDecimal("3"),
                "Year-end encashment")));
        log.warn("Demo data ready. Sign in as employee@acme.test, arjun@acme.test (Neha's manager), hr@acme.test (Engineering HR) or admin@acme.test (Super Admin)");
    }

    private static final Map<String, String> GENDERS = Map.ofEntries(Map.entry("E001", "FEMALE"), Map.entry("E002", "MALE"),
            Map.entry("E003", "FEMALE"), Map.entry("E004", "MALE"), Map.entry("E005", "FEMALE"), Map.entry("E006", "MALE"),
            Map.entry("E007", "FEMALE"), Map.entry("E008", "MALE"), Map.entry("E009", "FEMALE"), Map.entry("E010", "MALE"),
            Map.entry("E011", "FEMALE"));

    /** Work locations: location-specific holidays apply only to employees there. */
    private static final Map<String, String> LOCATIONS = Map.ofEntries(Map.entry("E001", "Bengaluru"), Map.entry("E002", "Bengaluru"),
            Map.entry("E003", "Mumbai"), Map.entry("E004", "Bengaluru"), Map.entry("E005", "Bengaluru"), Map.entry("E006", "Bengaluru"),
            Map.entry("E007", "Mumbai"), Map.entry("E008", "Mumbai"), Map.entry("E009", "Mumbai"), Map.entry("E010", "Delhi"),
            Map.entry("E011", "Delhi"));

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
                "Paid leave before and after childbirth: 26 weeks (130 working days) a year.", "#ec4899", false, false, true, true, "FEMALE", false));
        LeaveType ptl = config.createType(hrUser, new LeaveConfigService.LeaveTypeInput("PTL", "Paternity Leave",
                "Paid leave for fathers around the birth or adoption of a child.", "#0ea5e9", false, false, true, true, "MALE", false));
        LeaveType lwp = config.createType(hrUser, new LeaveConfigService.LeaveTypeInput("LWP", "Leave Without Pay",
                "Unpaid leave when paid leave runs out. Days are deducted from salary.", "#64748b", true, false, true, false, "ANY", true));
        LeaveType co = config.createType(hrUser, new LeaveConfigService.LeaveTypeInput("CO", "Compensatory Off",
                "Time off earned for working on a weekend or holiday. Claim it on the Comp-off page; approval credits it.", "#f59e0b", true, false, true));
        LeaveType brv = config.createType(hrUser, new LeaveConfigService.LeaveTypeInput("BRV", "Bereavement Leave",
                "Paid leave after the death of a close family member.", "#475569", false, false, true, true, "ANY", false));
        LeaveType mrg = config.createType(hrUser, new LeaveConfigService.LeaveTypeInput("MRG", "Marriage Leave",
                "Paid leave for your own wedding.", "#d946ef", false, false, true, true, "ANY", false));
        LeaveType rh = config.createType(hrUser, new LeaveConfigService.LeaveTypeInput("RH", "Restricted Holiday",
                "Optional festival holidays you pick yourself (2 a year).", "#14b8a6", false, false, true, true, "ANY", false));
        LeaveType shl = config.createType(hrUser, new LeaveConfigService.LeaveTypeInput("SHL", "Short Leave",
                "Leave by the hour for appointments or errands (up to 16 hours a year).", "#a855f7", false, false, true, true, "ANY", false, true));
        LocalDate from = LocalDate.of(2023, 1, 1);
        config.createPolicyVersion(hrUser, cl.getId(), from, new LeavePolicy.Rules(new BigDecimal("12"), AccrualMethod.UPFRONT, true,
                BigDecimal.ZERO, null, true, false, new BigDecimal("3"), 1, null, true, false, false, "No carry-forward."));
        config.createPolicyVersion(hrUser, sl.getId(), from, new LeavePolicy.Rules(new BigDecimal("10"), AccrualMethod.UPFRONT, true,
                BigDecimal.ZERO, null, true, false, null, 0, new BigDecimal("2"), true, false, true, "Certificate required beyond 2 days."));
        config.createPolicyVersion(hrUser, ml.getId(), from, new LeavePolicy.Rules(new BigDecimal("130"), AccrualMethod.UPFRONT, false,
                BigDecimal.ZERO, null, true, false, null, 0, null, true, false, false, "26 weeks (130 working days) per year; no carry-forward."));
        config.createPolicyVersion(hrUser, el.getId(), from, new LeavePolicy.Rules(new BigDecimal("18"), AccrualMethod.MONTHLY, true,
                new BigDecimal("15"), 3, true, false, new BigDecimal("20"), 7, null, true, false, false, "Accrues 1.5 days per month."));
        // Rules(allocation, accrual, prorate, carryMax, carryExpiry, reservePending, allowNegative, maxConsecutive,
        //       minNotice, documentAfter, cancelAfterApproval, countNonWorkingDays, backdated, notes)
        config.createPolicyVersion(hrUser, ptl.getId(), from, new LeavePolicy.Rules(new BigDecimal("15"), AccrualMethod.UPFRONT, false,
                BigDecimal.ZERO, null, true, false, new BigDecimal("15"), 0, null, true, false, true, "15 working days a year; no carry-forward."));
        config.createPolicyVersion(hrUser, lwp.getId(), from, new LeavePolicy.Rules(BigDecimal.ZERO, AccrualMethod.UPFRONT, false,
                BigDecimal.ZERO, null, true, true, new BigDecimal("30"), 0, null, true, false, true,
                "Unpaid. Use only when paid leave is exhausted; at most 30 days in one request."));
        config.createPolicyVersion(hrUser, co.getId(), from, new LeavePolicy.Rules(BigDecimal.ZERO, AccrualMethod.UPFRONT, false,
                BigDecimal.ZERO, null, true, false, new BigDecimal("2"), 1, null, true, false, false,
                "Claimed for weekend or holiday work and approved by your manager; unused comp-off lapses 90 days after the day worked."));
        config.createPolicyVersion(hrUser, brv.getId(), from, new LeavePolicy.Rules(new BigDecimal("5"), AccrualMethod.UPFRONT, false,
                BigDecimal.ZERO, null, true, false, new BigDecimal("5"), 0, null, true, false, true, "Up to 5 days; can be applied after the fact."));
        config.createPolicyVersion(hrUser, mrg.getId(), from, new LeavePolicy.Rules(new BigDecimal("5"), AccrualMethod.UPFRONT, false,
                BigDecimal.ZERO, null, true, false, new BigDecimal("5"), 14, null, true, false, false, "5 days, once; apply 2 weeks ahead."));
        config.createPolicyVersion(hrUser, shl.getId(), from, new LeavePolicy.Rules(new BigDecimal("2"), AccrualMethod.UPFRONT, false,
                BigDecimal.ZERO, null, true, false, null, 0, null, true, false, true, "Taken in hours: 16 hours (2 days) a year at 8 hours a day."));
        config.createPolicyVersion(hrUser, rh.getId(), from, new LeavePolicy.Rules(new BigDecimal("2"), AccrualMethod.UPFRONT, false,
                BigDecimal.ZERO, null, true, false, BigDecimal.ONE, 3, null, true, false, false, "2 optional holidays a year, one day at a time."));

        for (int year : List.of(2026, 2027)) {
            Map<String, String> hol = year == 2026
                    ? new TreeMap<>(Map.of("01-26", "Republic Day", "03-04", "Holi", "08-15", "Independence Day", "10-02", "Gandhi Jayanti",
                    "11-09", "Diwali", "12-25", "Christmas"))
                    : new TreeMap<>(Map.of("01-26", "Republic Day", "03-22", "Holi", "08-15", "Independence Day"));
            hol.forEach((md, name) -> config.addHoliday(hrUser, LocalDate.parse(year + "-" + md), name, false));
        }
        // Regional holidays: only employees at that location get the day off.
        config.addHoliday(hrUser, LocalDate.of(2027, 1, 14), "Makar Sankranti", "Bengaluru", false);
        config.addHoliday(hrUser, LocalDate.of(2027, 4, 7), "Gudi Padwa", "Mumbai", false);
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
        e.setGender(GENDERS.get(code));
        e.setWorkLocation(LOCATIONS.get(code));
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
