package com.hrp.platform.demo;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.domain.Department;
import com.hrp.hr.employees.domain.DepartmentRepository;
import com.hrp.hr.employees.domain.EmployeeProfile;
import com.hrp.hr.employees.domain.EmployeeProfileRepository;
import com.hrp.hr.employees.service.HrAppointmentService;
import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.hr.leave.service.ApprovalRouting;
import com.hrp.hr.leave.service.CompOffService;
import com.hrp.hr.leave.service.EncashmentService;
import com.hrp.hr.leave.service.LeaveConfigService;
import com.hrp.hr.leave.service.LeaveExceptionService;
import com.hrp.hr.leave.service.LeaveRequestService;
import com.hrp.hr.leave.service.PolicyDocumentService;
import com.hrp.hr.leave.service.WorkRequestService;
import com.hrp.platform.common.ShiftableClock;
import com.hrp.platform.org.Organization;
import com.hrp.platform.org.OrganizationRepository;
import com.hrp.platform.security.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.function.Supplier;

/**
 * Seeds a demonstration company, Nexora Technologies Pvt Ltd (only when hrp.demo.seed=true and the database is empty).
 * About 40 people in five departments and three offices, the 2026-27 Indian holiday calendar, and five months of
 * leave history. Every request goes through the real services, with the clock moved back to the day it was
 * submitted or decided, so balances, ledgers, approvals, audit and notifications look as if they really happened.
 */
@Component
public class DemoDataSeeder {

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    public static final String DOMAIN = "nexora.in";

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
    private final PasswordEncoder encoder;
    private final LeaveTypeRepository leaveTypes;
    private final HrAppointmentService hrAppointments;
    private final TransactionTemplate tx;
    private final ApprovalRouting routing;
    private final CompOffService compOff;
    private final EncashmentService encashment;
    private final WorkRequestService work;
    private final JdbcTemplate jdbc;

    public DemoDataSeeder(@Value("${hrp.demo.seed:false}") boolean enabled, @Value("${hrp.demo.password:}") String password,
                          OrganizationRepository orgs, AppUserRepository users, DepartmentRepository departments,
                          EmployeeProfileRepository employees, LeaveConfigService config, LeaveRequestService requests,
                          PolicyDocumentService policyDocs, LeaveExceptionService exceptions, CalendarService calendars,
                          RolePermissionService permissions, EmployeeDirectory directory, PasswordEncoder encoder,
                          LeaveTypeRepository leaveTypes, HrAppointmentService hrAppointments, PlatformTransactionManager txManager,
                          ApprovalRouting routing, CompOffService compOff, EncashmentService encashment, WorkRequestService work,
                          JdbcTemplate jdbc) {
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
        this.encoder = encoder;
        this.leaveTypes = leaveTypes;
        this.hrAppointments = hrAppointments;
        this.tx = new TransactionTemplate(txManager);
        this.routing = routing;
        this.compOff = compOff;
        this.encashment = encashment;
        this.work = work;
        this.jdbc = jdbc;
    }

    // ---------------------------------------------------------------- people

    /** One employee. Login email is firstname.lastname@nexora.in. */
    record Person(String code, String first, String last, String gender, String title, String dept, String manager,
                  String location, LocalDate joined) {
        String email() {
            return (first + "." + last).toLowerCase(Locale.ROOT) + "@" + DOMAIN;
        }
    }

    private static Person p(String code, String first, String last, String gender, String title, String dept, String manager,
                            String location, String joined) {
        return new Person(code, first, last, gender, title, dept, manager, location, LocalDate.parse(joined));
    }

    static final List<Person> PEOPLE = List.of(
            // People & HR (Mumbai head office)
            p("NX003", "Sunita", "Menon", "FEMALE", "Head of People", "HR", null, "Mumbai", "2019-04-01"),
            p("NX001", "Priya", "Sharma", "FEMALE", "HR Business Partner - Engineering", "HR", "NX003", "Mumbai", "2021-07-12"),
            p("NX002", "Kavya", "Nair", "FEMALE", "HR Business Partner - Customer Success", "HR", "NX003", "Bengaluru", "2022-02-01"),
            p("NX004", "Farhan", "Qureshi", "MALE", "HR Business Partner - Sales", "HR", "NX003", "Pune", "2023-01-16"),
            p("NX005", "Ritika", "Bose", "FEMALE", "HR Business Partner - Product", "HR", "NX003", "Bengaluru", "2023-08-07"),
            // Engineering (Bengaluru and Pune)
            p("NX009", "Vivek", "Krishnan", "MALE", "Director of Engineering", "ENG", null, "Bengaluru", "2018-09-03"),
            p("NX010", "Arjun", "Mehta", "MALE", "Engineering Manager - Platform", "ENG", "NX009", "Bengaluru", "2020-06-15"),
            p("NX011", "Deepa", "Raghavan", "FEMALE", "Engineering Manager - Mobile", "ENG", "NX009", "Pune", "2021-03-01"),
            p("NX012", "Neha", "Kapoor", "FEMALE", "Senior Software Engineer", "ENG", "NX010", "Bengaluru", "2022-04-18"),
            p("NX013", "Rahul", "Verma", "MALE", "Software Engineer", "ENG", "NX010", "Bengaluru", "2023-07-03"),
            p("NX014", "Ananya", "Iyer", "FEMALE", "QA Engineer", "ENG", "NX010", "Bengaluru", "2022-11-14"),
            p("NX015", "Vikram", "Singh", "MALE", "DevOps Engineer", "ENG", "NX010", "Bengaluru", "2026-06-22"),
            p("NX016", "Karthik", "Subramanian", "MALE", "Backend Engineer", "ENG", "NX010", "Bengaluru", "2021-10-04"),
            p("NX017", "Pooja", "Hegde", "FEMALE", "Frontend Engineer", "ENG", "NX010", "Bengaluru", "2023-02-20"),
            p("NX023", "Divya", "Pillai", "FEMALE", "Data Engineer", "ENG", "NX010", "Bengaluru", "2022-08-01"),
            p("NX018", "Siddharth", "Kulkarni", "MALE", "Android Engineer", "ENG", "NX011", "Pune", "2022-01-10"),
            p("NX019", "Shruti", "Deshpande", "FEMALE", "iOS Engineer", "ENG", "NX011", "Pune", "2021-12-06"),
            p("NX020", "Aniket", "Patil", "MALE", "Software Engineer", "ENG", "NX011", "Pune", "2024-07-15"),
            p("NX021", "Ishita", "Banerjee", "FEMALE", "QA Engineer", "ENG", "NX011", "Pune", "2023-09-11"),
            p("NX022", "Manish", "Tiwari", "MALE", "Senior Software Engineer", "ENG", "NX011", "Pune", "2020-11-23"),
            // Product & Design
            p("NX030", "Rohit", "Malhotra", "MALE", "Head of Product", "PRD", null, "Bengaluru", "2019-11-11"),
            p("NX031", "Sneha", "Reddy", "FEMALE", "Product Manager", "PRD", "NX030", "Bengaluru", "2022-05-02"),
            p("NX032", "Aditi", "Joshi", "FEMALE", "UX Designer", "PRD", "NX030", "Mumbai", "2023-03-13"),
            p("NX033", "Nikhil", "Bhat", "MALE", "Product Analyst", "PRD", "NX030", "Bengaluru", "2024-01-08"),
            p("NX034", "Tanvi", "Shah", "FEMALE", "UI Designer", "PRD", "NX030", "Mumbai", "2024-09-02"),
            // Customer Success
            p("NX040", "Kunal", "Desai", "MALE", "Customer Success Manager", "CS", null, "Mumbai", "2020-02-17"),
            p("NX041", "Rohan", "Das", "MALE", "Support Engineer", "CS", "NX040", "Mumbai", "2022-06-20"),
            p("NX042", "Meera", "Joshi", "FEMALE", "Customer Success Associate", "CS", "NX040", "Mumbai", "2023-10-09"),
            p("NX043", "Amit", "Chavan", "MALE", "Support Engineer", "CS", "NX040", "Pune", "2021-08-16"),
            p("NX044", "Neelam", "Gupta", "FEMALE", "Implementation Specialist", "CS", "NX040", "Mumbai", "2022-12-05"),
            p("NX045", "Sahil", "Khan", "MALE", "Support Engineer", "CS", "NX040", "Pune", "2024-04-01"),
            // Sales & Marketing
            p("NX050", "Aditya", "Rao", "MALE", "Head of Sales", "SALES", null, "Mumbai", "2019-08-05"),
            p("NX051", "Ritu", "Agarwal", "FEMALE", "Enterprise Account Executive", "SALES", "NX050", "Mumbai", "2021-05-24"),
            p("NX052", "Varun", "Saxena", "MALE", "Account Executive", "SALES", "NX050", "Bengaluru", "2022-09-19"),
            p("NX053", "Simran", "Kaur", "FEMALE", "Marketing Manager", "SALES", "NX050", "Mumbai", "2021-01-11"),
            p("NX054", "Harsh", "Vora", "MALE", "Content Marketing Specialist", "SALES", "NX053", "Mumbai", "2023-06-12"),
            p("NX055", "Lakshmi", "Narayanan", "FEMALE", "Inside Sales Representative", "SALES", "NX050", "Bengaluru", "2024-02-26"),
            p("NX056", "Gaurav", "Mishra", "MALE", "Business Development Executive", "SALES", "NX050", "Pune", "2023-11-20"));

    /** Department HR appointments: each HR partner looks after one department. People & HR goes to the Super Admin. */
    private static final Map<String, String> DEPARTMENT_HR = Map.of("ENG", "NX001", "CS", "NX002", "SALES", "NX004", "PRD", "NX005");

    private final Map<String, UUID> employeeIds = new HashMap<>();
    private final Map<String, AppUser> accounts = new HashMap<>();
    private final Map<UUID, String> codeByUser = new HashMap<>();
    private final Map<String, Person> byCode = new HashMap<>();
    private final Set<LocalDate> holidays = new HashSet<>();
    private final Random rnd = new Random(20260701L);
    private int submitted, skipped;

    // ---------------------------------------------------------------- entry point

    @EventListener(ApplicationReadyEvent.class)
    public void seed() {
        if (!enabled) return;
        if (orgs.count() > 0) return;
        if (password == null || password.length() < 10) {
            log.warn("Demo seed skipped: hrp.demo.password (DEMO_PASSWORD) must be at least 10 characters");
            return;
        }
        log.warn("Seeding DEMO data for Nexora Technologies (hrp.demo.seed=true). Never enable this in production.");
        Thread keepAwake = keepAwake();
        try {
            seedAll();
        } finally {
            if (keepAwake != null) keepAwake.interrupt();
        }
    }

    /**
     * Seeding takes several minutes on a small free instance. Free hosts (Render) stop an instance that gets no
     * outside visits for 15 minutes, which would cut the seed short, so the app visits its own public address
     * every 4 minutes until the seed is done.
     */
    private Thread keepAwake() {
        String url = System.getenv("RENDER_EXTERNAL_URL");
        if (url == null || url.isBlank()) return null;
        java.net.http.HttpClient client = java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
        java.net.URI health = java.net.URI.create(url.replaceAll("/+$", "") + "/healthz");
        return Thread.ofVirtual().name("demo-seed-keep-awake").start(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    Thread.sleep(Duration.ofMinutes(4));
                    client.send(java.net.http.HttpRequest.newBuilder(health).timeout(Duration.ofSeconds(30)).GET().build(),
                            java.net.http.HttpResponse.BodyHandlers.discarding());
                } catch (InterruptedException e) {
                    return;
                } catch (Exception e) {
                    log.debug("Keep-awake visit failed: {}", e.getMessage());
                }
            }
        });
    }

    private void seedAll() {
        long started = System.currentTimeMillis();
        UUID orgId = tx.execute(s -> seedOrganization());
        // Leave goes to the reporting manager, then the department HR; 10 or more days also need a Super Admin.
        tx.executeWithoutResult(s -> routing.replaceSteps(principal(orgId, "ADMIN"), List.of(
                new ApprovalRouting.Step(1, ApprovalRouting.Approver.REPORTING_MANAGER, null),
                new ApprovalRouting.Step(2, ApprovalRouting.Approver.DEPARTMENT_HR, null),
                new ApprovalRouting.Step(3, ApprovalRouting.Approver.SUPER_ADMIN, new BigDecimal("10")))));
        // Earned Leave can be encashed (up to 10 days a year, keeping 5); WFH is capped at 8 days a month.
        tx.executeWithoutResult(s -> {
            CurrentUser admin = principal(orgId, "ADMIN");
            encashment.updateRule(admin, typeId(orgId, "EL"), true, new BigDecimal("10"), new BigDecimal("5"));
            work.updatePolicy(admin, 8);
        });

        LocalDate today = calendars.today(orgId);
        seedSpecialCases(orgId, today);
        seedHistory(orgId, today);
        seedUpcoming(orgId, today);
        seedWorkRequests(orgId, today);
        seedCompOffAndEncashment(orgId, today);

        tx.executeWithoutResult(s -> exceptions.detect(orgId));
        // Older notifications were read long ago; only the last few days stay unread.
        jdbc.update("update notification set read_at = created_at + interval '2 hours' where organization_id = ? and created_at < ?",
                orgId, java.sql.Timestamp.from(Instant.now().minus(Duration.ofDays(4))));
        jdbc.update("""
                update notification_delivery set status = 'DELIVERED', delivered_at = now()
                where status = 'PENDING' and notification_id in (select id from notification where organization_id = ?)""", orgId);
        log.warn("Demo data ready in {} s: {} people, {} leave requests ({} skipped by the rules). "
                        + "Sign in as neha.kapoor@{} (employee), arjun.mehta@{} (her manager), priya.sharma@{} (Engineering HR) or admin@{} (Super Admin)",
                (System.currentTimeMillis() - started) / 1000, PEOPLE.size(), submitted, skipped, DOMAIN, DOMAIN, DOMAIN, DOMAIN);
    }

    // ---------------------------------------------------------------- organisation, policies, calendar

    private UUID seedOrganization() {
        Organization org = orgs.save(new Organization(UUID.randomUUID(), "Nexora Technologies Pvt Ltd", "nexora", "Asia/Kolkata"));
        UUID o = org.getId();
        Map<String, Department> depts = new LinkedHashMap<>();
        depts.put("ENG", departments.save(new Department(o, "ENG", "Engineering")));
        depts.put("PRD", departments.save(new Department(o, "PRD", "Product & Design")));
        depts.put("CS", departments.save(new Department(o, "CS", "Customer Success")));
        depts.put("SALES", departments.save(new Department(o, "SALES", "Sales & Marketing")));
        depts.put("HR", departments.save(new Department(o, "HR", "People & HR")));

        for (Person p : PEOPLE) person(o, p, depts.get(p.dept()));
        // Super Admin: no employee profile; controls policies, AI settings, HR appointments and HR leave.
        AppUser admin = new AppUser(UUID.randomUUID(), o, "admin@" + DOMAIN, encoder.encode(password), "Super Admin");
        admin.setRoles(Set.of("PLATFORM_ADMIN"));
        users.save(admin);
        accounts.put("ADMIN", admin);
        codeByUser.put(admin.getId(), "ADMIN");

        CurrentUser hrUser = principal(o, "ADMIN");
        DEPARTMENT_HR.forEach((dept, code) -> hrAppointments.appoint(hrUser,
                new HrAppointmentService.AppointInput(employeeIds.get(code), depts.get(dept).getId(), null, null)));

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
        // Rules(allocation, accrual, prorate, carryMax, carryExpiry, reservePending, allowNegative, maxConsecutive,
        //       minNotice, documentAfter, cancelAfterApproval, countNonWorkingDays, backdated, notes)
        config.createPolicyVersion(hrUser, cl.getId(), from, new LeavePolicy.Rules(new BigDecimal("12"), AccrualMethod.UPFRONT, true,
                BigDecimal.ZERO, null, true, false, new BigDecimal("3"), 1, null, true, false, false, "No carry-forward."));
        config.createPolicyVersion(hrUser, sl.getId(), from, new LeavePolicy.Rules(new BigDecimal("10"), AccrualMethod.UPFRONT, true,
                BigDecimal.ZERO, null, true, false, null, 0, new BigDecimal("2"), true, false, true, "Certificate required beyond 2 days."));
        config.createPolicyVersion(hrUser, ml.getId(), from, new LeavePolicy.Rules(new BigDecimal("130"), AccrualMethod.UPFRONT, false,
                BigDecimal.ZERO, null, true, false, null, 0, null, true, false, false, "26 weeks (130 working days) per year; no carry-forward."));
        config.createPolicyVersion(hrUser, el.getId(), from, new LeavePolicy.Rules(new BigDecimal("18"), AccrualMethod.MONTHLY, true,
                new BigDecimal("15"), 3, true, false, new BigDecimal("20"), 7, null, true, false, false, "Accrues 1.5 days per month."));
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

        // National holidays (all offices).
        Map<String, String> national = new TreeMap<>();
        national.put("2026-01-26", "Republic Day");
        national.put("2026-03-04", "Holi");
        national.put("2026-03-20", "Id-ul-Fitr");
        national.put("2026-04-03", "Good Friday");
        national.put("2026-08-15", "Independence Day");
        national.put("2026-10-02", "Gandhi Jayanti");
        national.put("2026-10-20", "Dussehra");
        national.put("2026-11-09", "Diwali (Balipratipada)");
        national.put("2026-12-25", "Christmas");
        national.put("2027-01-26", "Republic Day");
        national.put("2027-03-22", "Holi");
        national.put("2027-03-26", "Good Friday");
        national.forEach((d, name) -> {
            config.addHoliday(hrUser, LocalDate.parse(d), name, false);
            holidays.add(LocalDate.parse(d));
        });
        // Regional holidays: only employees at that office get the day off.
        regional(hrUser, "2026-03-19", "Ugadi", "Bengaluru");
        regional(hrUser, "2026-03-19", "Gudi Padwa", "Mumbai", "Pune");
        regional(hrUser, "2026-05-01", "Maharashtra Day", "Mumbai", "Pune");
        regional(hrUser, "2026-09-14", "Ganesh Chaturthi", "Mumbai", "Pune");
        regional(hrUser, "2026-11-02", "Kannada Rajyotsava (observed)", "Bengaluru");
        regional(hrUser, "2027-01-14", "Makar Sankranti", "Bengaluru");
        regional(hrUser, "2027-04-07", "Gudi Padwa", "Mumbai", "Pune");

        config.updateWorkingCalendar(hrUser, EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), "Asia/Kolkata", org.getVersion());
        config.upsertStaffingRule(hrUser, null, null, new BigDecimal("34"), null, true);
        config.upsertStaffingRule(hrUser, null, depts.get("ENG").getId(), new BigDecimal("40"), 3, true);

        policyDocs.publish(hrUser, policyDocs.create(hrUser, "Nexora Leave Policy", "2026.1", LocalDate.of(2026, 1, 1), POLICY).getId());
        return o;
    }

    private void regional(CurrentUser hrUser, String date, String name, String... locations) {
        for (String location : locations) config.addHoliday(hrUser, LocalDate.parse(date), name, location, false);
    }

    // ---------------------------------------------------------------- hand-picked stories

    private void seedSpecialCases(UUID orgId, LocalDate today) {
        UUID el = typeId(orgId, "EL"), sl = typeId(orgId, "SL"), cl = typeId(orgId, "CL");

        // Shruti is on maternity leave right now (16 weeks; three approval steps because it is 10+ days).
        LocalDate mlStart = today.minusWeeks(11).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        story(orgId, "NX019", "ML", mlStart, mlStart.plusWeeks(16).minusDays(3), DayPortion.FULL,
                "Maternity leave as advised by my doctor", mlStart.minusWeeks(4), 3, "Congratulations and take care!");
        // Karthik's paternity leave last month.
        LocalDate ptlStart = today.minusWeeks(5).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        story(orgId, "NX016", "PTL", ptlStart, ptlStart.plusDays(11), DayPortion.FULL,
                "Paternity leave - baby due this week", ptlStart.minusDays(10), 3, "Congratulations Karthik!");
        // Nikhil's bereavement leave, applied after the fact.
        LocalDate brv = workday(today.minusDays(40));
        story(orgId, "NX033", "BRV", brv, addWorkdays(brv, 2), DayPortion.FULL,
                "Grandfather passed away; travelling to Udupi for the rites", brv.plusDays(1), 2, "Very sorry for your loss.");
        // Amit ran out of paid leave during a family emergency.
        LocalDate lwp = workday(today.minusDays(55));
        story(orgId, "NX043", "LWP", lwp, addWorkdays(lwp, 1), DayPortion.FULL,
                "Family emergency in Nashik; paid leave exhausted", lwp.minusDays(1), 2, null);

        // Neha (the demo employee): a past holiday, a sick day, and two things waiting right now.
        LocalDate trip = workday(today.minusDays(48));
        story(orgId, "NX012", "EL", trip, addWorkdays(trip, 3), DayPortion.FULL, "Family trip to Coorg", trip.minusDays(18), 2, "Enjoy the trip!");
        LocalDate sick = workday(today.minusDays(19));
        story(orgId, "NX012", "SL", sick, sick, DayPortion.FULL, "Fever and body ache", sick, 2, "Get well soon");
        LocalDate halfDay = workday(today.plusDays(6));
        story(orgId, "NX012", "CL", halfDay, halfDay, DayPortion.FIRST_HALF, "Passport appointment at the PSK", Instant.now().minus(Duration.ofHours(20)), 0, null);

        // Arjun (manager) wants a year-end break: his manager approved, now Engineering HR must decide.
        LocalDate arjunTrip = workday(today.plusDays(16));
        story(orgId, "NX010", "EL", arjunTrip, addWorkdays(arjunTrip, 3), DayPortion.FULL, "Year-end vacation with family in Kerala",
                Instant.now().minus(Duration.ofDays(2)), 1, "Fine by me - please hand over the on-call rota");
        // Manish's paternity leave: 10 days, so after manager and HR it waits for the Super Admin.
        LocalDate baby = workday(today.plusDays(12));
        story(orgId, "NX022", "PTL", baby, addWorkdays(baby, 9), DayPortion.FULL, "Paternity leave - our first baby is due",
                Instant.now().minus(Duration.ofDays(3)), 2, "Many congratulations!");
        // Pooja applied for marriage leave; waiting for Arjun.
        LocalDate pooja = workday(today.plusDays(30));
        story(orgId, "NX017", "MRG", pooja, addWorkdays(pooja, 4), DayPortion.FULL, "Own wedding in Mangaluru",
                Instant.now().minus(Duration.ofHours(6)), 0, null);
        // Priya (HR) takes a day off: HR leave goes to the Super Admin.
        LocalDate priya = workday(today.plusDays(9));
        story(orgId, "NX001", "CL", priya, priya, DayPortion.FULL, "Daughter's annual day at school",
                Instant.now().minus(Duration.ofHours(30)), 0, null);
        // Rohan's leave was rejected during a client go-live.
        LocalDate rohan = workday(today.minusDays(26));
        rejected(orgId, "NX041", cl, rohan, addWorkdays(rohan, 1), "Cousin's engagement in Surat", rohan.minusDays(6),
                "Acme Bank go-live is that week; can you move it by a week?");
        // A sick day for Rahul today.
        story(orgId, "NX013", "SL", workday(today), workday(today), DayPortion.FULL, "Migraine since morning",
                Instant.now().minus(Duration.ofHours(3)), 0, null);
        log.info("Demo special cases seeded");
    }

    // ---------------------------------------------------------------- five months of random but realistic history

    private static final String[] CL_REASONS = {"Personal work", "Bank and documentation work", "Family function", "Visiting parents",
            "Passport verification", "Child's school event", "House shifting", "Vehicle service and RTO work", "Friend's wedding",
            "Property registration", "Parent-teacher meeting", "Aadhaar and PAN update"};
    private static final String[] SL_REASONS = {"Fever and cold", "Viral infection", "Migraine", "Stomach infection", "Dental treatment",
            "Back pain, doctor advised rest", "Eye infection", "Throat infection", "Food poisoning"};
    private static final String[] EL_REASONS = {"Family vacation to Goa", "Trip to native place", "Sister's wedding", "Vacation in Manali",
            "Diwali at home town", "Kerala trip with family", "Pilgrimage to Tirupati", "Rajasthan road trip", "Visiting grandparents in Kolkata",
            "Brother's wedding in Jaipur", "Trek in Uttarakhand"};
    private static final String[] RH_REASONS = {"Onam", "Raksha Bandhan", "Janmashtami", "Karva Chauth", "Bhai Dooj", "Guru Nanak Jayanti",
            "Chhath Puja"};
    private static final String[] APPROVE_COMMENTS = {null, null, "Approved", "Approved, enjoy!", "OK", "Take care", "Noted, approved"};
    private static final String[] REJECT_REASONS = {"Sprint release that week; please pick other dates",
            "Two team members are already off on those days", "Client go-live; can we move this by a week?",
            "Quarter-end close; please re-apply next week"};
    private static final String[] CANCEL_REASONS = {"Plans changed", "Trip postponed", "No longer needed", "Rescheduled to next month"};

    private void seedHistory(UUID orgId, LocalDate today) {
        LocalDate from = today.minusMonths(5).withDayOfMonth(1);
        int span = (int) (today.minusDays(3).toEpochDay() - from.toEpochDay());
        for (Person p : PEOPLE) {
            int count = 3 + rnd.nextInt(3);
            for (int i = 0; i < count; i++) {
                LocalDate start = workday(from.plusDays(rnd.nextInt(span)));
                if (start.isBefore(p.joined().plusDays(30)) || !start.isBefore(today)) continue;
                int pick = rnd.nextInt(100);
                if (pick < 42) randomLeave(orgId, p, "CL", start, 1 + (rnd.nextInt(4) == 0 ? 1 : 0),
                        rnd.nextInt(6) == 0 ? DayPortion.SECOND_HALF : DayPortion.FULL, CL_REASONS, 2 + rnd.nextInt(9));
                else if (pick < 68) randomLeave(orgId, p, "SL", start, 1 + (rnd.nextInt(3) == 0 ? 1 : 0), DayPortion.FULL, SL_REASONS, -rnd.nextInt(2));
                else if (pick < 92) randomLeave(orgId, p, "EL", start, 2 + rnd.nextInt(4), DayPortion.FULL, EL_REASONS, 10 + rnd.nextInt(20));
                else randomLeave(orgId, p, "RH", start, 1, DayPortion.FULL, RH_REASONS, 4 + rnd.nextInt(10));
            }
        }
        log.info("Demo history seeded");
    }

    /** One past request with a realistic outcome: mostly approved, sometimes rejected or withdrawn. */
    private void randomLeave(UUID orgId, Person p, String type, LocalDate start, int days, DayPortion portion, String[] reasons, int noticeDays) {
        LocalDate end = portion == DayPortion.FULL ? addWorkdays(start, days - 1) : start;
        String reason = "RH".equals(type) ? "Festival: " + pick(reasons) : pick(reasons);
        Instant submittedAt = at(start.minusDays(noticeDays), 9 + rnd.nextInt(9));
        int outcome = rnd.nextInt(100);
        LeaveRequest r = submitAt(orgId, p.code(), typeId(orgId, type), start, end, portion, reason, submittedAt);
        if (r == null) return;
        if (outcome < 86) advance(orgId, r, submittedAt, 9, pick(APPROVE_COMMENTS));
        else if (outcome < 93) reject(orgId, r, submittedAt.plus(Duration.ofHours(4 + rnd.nextInt(20))), pick(REJECT_REASONS));
        else cancelAt(orgId, p.code(), r, submittedAt.plus(Duration.ofHours(6 + rnd.nextInt(40))), pick(CANCEL_REASONS));
    }

    private void seedUpcoming(UUID orgId, LocalDate today) {
        for (Person p : PEOPLE) {
            if (rnd.nextInt(100) >= 45) continue;
            boolean planned = rnd.nextBoolean();
            LocalDate start = workday(today.plusDays(planned ? 9 + rnd.nextInt(40) : 2 + rnd.nextInt(12)));
            String type = planned ? "EL" : "CL";
            int days = planned ? 2 + rnd.nextInt(4) : 1;
            LocalDate end = addWorkdays(start, days - 1);
            Instant submittedAt = Instant.now().minus(Duration.ofHours(2 + rnd.nextInt(96)));
            LeaveRequest r = submitAt(orgId, p.code(), typeId(orgId, type), start, end, DayPortion.FULL,
                    planned ? pick(EL_REASONS) : pick(CL_REASONS), submittedAt);
            if (r == null) continue;
            int stage = rnd.nextInt(100);
            if (stage < 40) advance(orgId, r, submittedAt, 9, pick(APPROVE_COMMENTS));
            else if (stage < 70) advance(orgId, r, submittedAt, 1, pick(APPROVE_COMMENTS));
            // else: still waiting for the reporting manager
        }
        log.info("Demo upcoming leave seeded");
    }

    // ---------------------------------------------------------------- WFH, on-duty, comp-off, encashment

    private void seedWorkRequests(UUID orgId, LocalDate today) {
        String[] wfh = {"Internet technician visit at home", "Waiting for a furniture delivery", "Focus time for the design document",
                "Mild cold, avoiding the office", "Parents visiting; working from home", "Society water-tank cleaning"};
        List<String> remote = List.of("NX012", "NX013", "NX014", "NX017", "NX018", "NX020", "NX022", "NX031", "NX032", "NX034", "NX044", "NX054");
        for (String code : remote) {
            for (int i = 0; i < 2; i++) {
                LocalDate day = workday(today.minusDays(5 + rnd.nextInt(110)));
                Instant asked = at(day.minusDays(1 + rnd.nextInt(3)), 11);
                workAt(orgId, code, WorkRequest.Kind.WFH, day, day, null, pick(wfh), asked, true);
            }
        }
        // Happening now: pending WFH and on-duty requests.
        LocalDate monday = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        workAt(orgId, "NX012", WorkRequest.Kind.WFH, monday, monday.plusDays(1), null, "Writing the release notes and test plan",
                Instant.now().minus(Duration.ofHours(5)), false);
        workAt(orgId, "NX020", WorkRequest.Kind.WFH, monday.plusDays(2), monday.plusDays(2), null, "Plumber visit at home",
                Instant.now().minus(Duration.ofHours(26)), false);
        workAt(orgId, "NX052", WorkRequest.Kind.ON_DUTY, monday.plusDays(3), monday.plusDays(3), "Infosys campus, Electronic City",
                "Product demo for the procurement team", Instant.now().minus(Duration.ofDays(2)), true);
        workAt(orgId, "NX044", WorkRequest.Kind.ON_DUTY, monday.plusDays(1), monday.plusDays(2), "HDFC Life office, Lower Parel",
                "On-site implementation and user training", Instant.now().minus(Duration.ofHours(8)), false);
        LocalDate expo = workday(today.minusDays(33));
        workAt(orgId, "NX053", WorkRequest.Kind.ON_DUTY, expo, addWorkdays(expo, 1), "Jio World Convention Centre, Mumbai",
                "Nexora stall at the SaaS Expo", at(expo.minusDays(10), 15), true);
        log.info("Demo WFH and on-duty seeded");
    }

    private void seedCompOffAndEncashment(UUID orgId, LocalDate today) {
        // Weekend work: Rohan's approved comp-off, Neha's claim waiting for Arjun.
        LocalDate rohanSat = today.minusWeeks(3).with(TemporalAdjusters.previousOrSame(DayOfWeek.SATURDAY));
        safe(() -> ShiftableClock.runAt(at(rohanSat.plusDays(2), 10), () -> tx.execute(s -> {
            var c = compOff.request(principal(orgId, "NX041"), rohanSat, BigDecimal.ONE, "Weekend database migration for Acme Bank");
            return compOff.decide(principal(orgId, "NX040"), c.getId(), true, "Thanks for covering the weekend", c.getVersion());
        })));
        LocalDate lastSat = today.with(TemporalAdjusters.previous(DayOfWeek.SATURDAY));
        safe(() -> ShiftableClock.runAt(Instant.now().minus(Duration.ofHours(30)), () -> tx.execute(s ->
                compOff.request(principal(orgId, "NX012"), lastSat, BigDecimal.ONE, "Production release support over the weekend"))));
        // Year-end Earned Leave encashment: Sunita's was approved, Manish's is waiting.
        safe(() -> ShiftableClock.runAt(Instant.now().minus(Duration.ofDays(6)), () -> tx.execute(s -> {
            var e = encashment.request(principal(orgId, "NX003"), typeId(orgId, "EL"), new BigDecimal("4"), "Year-end encashment");
            return encashment.decide(principal(orgId, "ADMIN"), e.getId(), true, "Approved for December payroll", e.getVersion());
        })));
        safe(() -> ShiftableClock.runAt(Instant.now().minus(Duration.ofHours(28)), () -> tx.execute(s ->
                encashment.request(principal(orgId, "NX022"), typeId(orgId, "EL"), new BigDecimal("3"), "Year-end encashment"))));
        log.info("Demo comp-off and encashment seeded");
    }

    // ---------------------------------------------------------------- helpers: requests

    /** A scripted request: submitted at {@code submittedAt}, then approved through {@code approvals} steps. */
    private void story(UUID orgId, String code, String type, LocalDate start, LocalDate end, DayPortion portion, String reason,
                       Object submitted, int approvals, String comment) {
        Instant submittedAt = submitted instanceof Instant i ? i : at((LocalDate) submitted, 10);
        LeaveRequest r = submitAt(orgId, code, typeId(orgId, type), start, end, portion, reason, submittedAt);
        if (r != null && approvals > 0) advance(orgId, r, submittedAt, approvals, comment);
    }

    private void rejected(UUID orgId, String code, UUID type, LocalDate start, LocalDate end, String reason, LocalDate submittedOn, String why) {
        Instant submittedAt = at(submittedOn, 11);
        LeaveRequest r = submitAt(orgId, code, type, start, end, DayPortion.FULL, reason, submittedAt);
        if (r != null) reject(orgId, r, submittedAt.plus(Duration.ofHours(5)), why);
    }

    private LeaveRequest submitAt(UUID orgId, String code, UUID type, LocalDate start, LocalDate end, DayPortion portion,
                                  String reason, Instant when) {
        try {
            LeaveRequest r = ShiftableClock.runAt(cap(when), () -> requests.submit(principal(orgId, code),
                    new LeaveRequestService.RequestInput(type, start, end, portion, portion, reason), "seed-" + code + "-" + start + "-" + type));
            submitted++;
            return r;
        } catch (RuntimeException e) {
            skipped++;
            log.debug("Demo request skipped ({} {} {}): {}", code, start, reason, e.getMessage());
            return null;
        }
    }

    /** Approves up to {@code steps} approval steps, each a few hours after the previous one. */
    private LeaveRequest advance(UUID orgId, LeaveRequest r, Instant after, int steps, String comment) {
        Instant when = after;
        for (int i = 0; i < steps && r != null && r.getStatus() == LeaveStatus.PENDING; i++) {
            String approver = approverOf(r);
            if (approver == null) break;
            when = cap(when.plus(Duration.ofHours(2 + rnd.nextInt(20))));
            LeaveRequest current = r;
            Instant stepAt = when;
            r = attempt(() -> ShiftableClock.runAt(stepAt, () ->
                    requests.approve(principal(orgId, approver), current.getId(), current.getVersion(), comment)));
        }
        return r;
    }

    private void reject(UUID orgId, LeaveRequest r, Instant at, String reason) {
        String approver = approverOf(r);
        if (approver == null) return;
        attempt(() -> ShiftableClock.runAt(cap(at), () -> requests.reject(principal(orgId, approver), r.getId(), r.getVersion(), reason)));
    }

    private void cancelAt(UUID orgId, String code, LeaveRequest r, Instant at, String reason) {
        attempt(() -> ShiftableClock.runAt(cap(at), () -> requests.cancel(principal(orgId, code), r.getId(), r.getVersion(), reason)));
    }

    /** The person who decides the request's current step: preferably a manager or HR rather than the Super Admin. */
    private String approverOf(LeaveRequest r) {
        Set<UUID> ids = tx.execute(s -> routing.currentApprovers(r));
        if (ids == null) return null;
        String fallback = null;
        for (UUID id : ids) {
            String code = codeByUser.get(id);
            if (code == null) continue;
            if (!"ADMIN".equals(code)) return code;
            fallback = code;
        }
        return fallback;
    }

    private void workAt(UUID orgId, String code, WorkRequest.Kind kind, LocalDate start, LocalDate end, String place, String reason,
                        Instant asked, boolean approve) {
        safe(() -> {
            WorkRequest w = ShiftableClock.runAt(cap(asked), () -> tx.execute(s -> work.request(principal(orgId, code), kind, start, end, place, reason)));
            if (!approve || w == null) return;
            String decider = deciderFor(code);
            ShiftableClock.runAt(cap(asked.plus(Duration.ofHours(3 + rnd.nextInt(18)))), () -> tx.execute(s ->
                    work.decide(principal(orgId, decider), w.getId(), true, null, w.getVersion())));
        });
    }

    /** Reporting manager if there is one, otherwise the department HR, otherwise the Super Admin. */
    private String deciderFor(String code) {
        Person p = byCode.get(code);
        if (p.manager() != null) return p.manager();
        return DEPARTMENT_HR.getOrDefault(p.dept(), "ADMIN");
    }

    private <T> T attempt(Supplier<T> work) {
        try {
            return work.get();
        } catch (RuntimeException e) {
            log.debug("Demo step skipped: {}", e.getMessage());
            return null;
        }
    }

    private void safe(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            log.info("Demo item skipped: {}", e.getMessage());
        }
    }

    // ---------------------------------------------------------------- helpers: dates

    /** Never later than a minute ago, so nothing is recorded in the future. */
    private static Instant cap(Instant t) {
        Instant latest = Instant.now().minusSeconds(60);
        return t.isAfter(latest) ? latest : t;
    }

    private Instant at(LocalDate day, int hour) {
        return day.atTime(hour, rnd.nextInt(60)).atZone(IST).toInstant();
    }

    private boolean working(LocalDate d) {
        return d.getDayOfWeek().getValue() <= 5 && !holidays.contains(d);
    }

    private LocalDate workday(LocalDate d) {
        while (!working(d)) d = d.plusDays(1);
        return d;
    }

    private LocalDate addWorkdays(LocalDate start, int days) {
        LocalDate d = start;
        for (int i = 0; i < days; ) {
            d = d.plusDays(1);
            if (working(d)) i++;
        }
        return d;
    }

    private <T> T pick(T[] items) {
        return items[rnd.nextInt(items.length)];
    }

    // ---------------------------------------------------------------- helpers: people

    private final Map<String, UUID> typeIds = new HashMap<>();

    private UUID typeId(UUID orgId, String code) {
        return typeIds.computeIfAbsent(code, c ->
                tx.execute(s -> leaveTypes.findByOrganizationIdAndCodeIgnoreCase(orgId, c).orElseThrow().getId()));
    }

    private void person(UUID org, Person p, Department dept) {
        AppUser u = new AppUser(UUID.randomUUID(), org, p.email(), encoder.encode(password), p.first() + " " + p.last());
        u.setRoles(new HashSet<>(Set.of("EMPLOYEE")));
        users.save(u);
        accounts.put(p.code(), u);
        codeByUser.put(u.getId(), p.code());
        byCode.put(p.code(), p);
        EmployeeProfile e = new EmployeeProfile(org, p.code(), p.first(), p.last(), p.email(), p.joined());
        e.setJobTitle(p.title());
        e.setGender(p.gender());
        e.setWorkLocation(p.location());
        e.setDepartmentId(dept.getId());
        if (p.manager() != null) e.setManagerId(employeeIds.get(p.manager()));
        e.setUserId(u.getId());
        employees.save(e);
        employeeIds.put(p.code(), e.getId());
    }

    private CurrentUser principal(UUID org, String code) {
        AppUser u = accounts.get(code);
        Set<String> roles = Set.copyOf(users.findById(u.getId()).orElse(u).getRoles());
        return new CurrentUser(u.getId(), org, employeeIds.get(code), u.getEmail(), u.getDisplayName(),
                roles, permissions.permissionsFor(roles));
    }

    static final String POLICY = """
            # Nexora Leave Policy

            ## Purpose and scope
            This policy applies to all employees of Nexora Technologies Pvt Ltd in the Mumbai, Pune and Bengaluru offices. It describes Casual Leave (CL), Sick Leave (SL), Earned Leave (EL) and the special leave types. The leave year runs from 1 January to 31 December.

            ## Working days and holidays
            Leave is charged only for working days (Monday to Friday). Weekends and published public holidays that fall inside a leave request are not charged. Regional holidays apply only to employees of that office. Half-day leave (first half or second half) is charged as 0.5 days.

            ## Casual Leave
            Employees receive 12 days of Casual Leave per year, credited on 1 January. Employees who join during the year receive a prorated allocation. Casual Leave requires one day of notice and at most 3 days can be taken in one request. Unused Casual Leave lapses at the end of the year and is not carried forward.

            ## Sick Leave
            Employees receive 10 days of Sick Leave per year. Sick Leave may be requested for past dates within the last 60 days. A medical certificate is required when a request is longer than 2 days. Medical details are visible only to the employee and authorised HR staff.

            ## Earned Leave
            Earned Leave accrues at 1.5 days per month (18 days per year), credited at the start of each month in which the employee is employed on the 15th. Requests require 7 days of notice and may not exceed 20 working days at a time. Up to 15 unused days carry forward to the next year; carried-forward days that are not used by 31 March expire. Up to 10 days a year can be encashed, as long as 5 days remain.

            ## Applying and approvals
            Requests are submitted through the Leave Management System. They are approved first by the reporting manager and then by the HR business partner of the employee's department. Requests of 10 or more days also need a Super Admin. Leave requested by HR staff is approved by a Super Admin. Days are reserved from the balance while a request is pending. Nobody can approve their own request.

            ## Work from home and on-duty
            Employees may work from home up to 8 days a month with their manager's approval. Client visits and events are recorded as on-duty and do not use leave.

            ## Cancellation
            Pending requests can be cancelled at any time. Approved leave can be cancelled by the employee before it starts; the days are returned to the balance. Approved leave that has already started can only be changed by HR.

            ## Questions
            Questions not answered by this policy should be raised with your HR business partner or with people@nexora.in.
            """;
}
