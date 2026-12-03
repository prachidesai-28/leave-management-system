package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.LeaveModule;
import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.reporting.ReportParams;
import com.hrp.platform.reporting.ReportProvider;
import com.hrp.platform.reporting.ReportResult;
import com.hrp.platform.reporting.ReportResult.Chart;
import com.hrp.platform.reporting.ReportResult.Column;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.Permissions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.time.temporal.IsoFields;
import java.util.*;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

/**
 * Predefined, permission-scoped leave reports. These back the Reports page, CSV export and the
 * AI report generator (which can only choose a report id and typed parameters).
 */
@Configuration
public class LeaveReports {

    private static final List<String> REPORT_PERMS = List.of(Permissions.LEAVE_REPORT_ORG, Permissions.LEAVE_REPORT_TEAM);

    private final AbsenceIndex absences;
    private final EmployeeDirectory directory;
    private final LeaveAccess access;
    private final LeaveTypeRepository types;
    private final LeaveRequestRepository requests;
    private final BalanceLedgerService ledger;
    private final LeaveConfigService config;
    private final CalendarService calendars;
    private final TransactionTemplate tx;

    public LeaveReports(AbsenceIndex absences, EmployeeDirectory directory, LeaveAccess access, LeaveTypeRepository types,
                        LeaveRequestRepository requests, BalanceLedgerService ledger, LeaveConfigService config,
                        CalendarService calendars, org.springframework.transaction.PlatformTransactionManager txManager) {
        this.absences = absences;
        this.directory = directory;
        this.access = access;
        this.types = types;
        this.requests = requests;
        this.ledger = ledger;
        this.config = config;
        this.calendars = calendars;
        this.tx = new TransactionTemplate(txManager);
    }

    // ------------------------------------------------------------------ scope

    record Scoped(LeaveAccess.Scope scope, Optional<Set<UUID>> employees) {}

    Scoped scope(CurrentUser user, ReportParams p) {
        LeaveAccess.Scope requested = p.scope() == null ? null : LeaveAccess.Scope.valueOf(p.scope());
        LeaveAccess.Scope scope;
        if (requested == LeaveAccess.Scope.ORG || (requested == null && user.has(Permissions.LEAVE_REPORT_ORG))) {
            if (!user.has(Permissions.LEAVE_REPORT_ORG)) throw ApiException.forbidden("Organization-wide reports require HR reporting access");
            scope = LeaveAccess.Scope.ORG;
        } else if (requested == LeaveAccess.Scope.SELF) {
            scope = LeaveAccess.Scope.SELF;
        } else {
            if (!user.has(Permissions.LEAVE_REPORT_TEAM) && !user.has(Permissions.LEAVE_REPORT_ORG)) throw ApiException.forbidden("Team reports require manager access");
            scope = LeaveAccess.Scope.TEAM;
        }
        return new Scoped(scope, access.employeesForScope(user, scope));
    }

    Map<String, Object> filters(CurrentUser user, Scoped s, ReportParams p) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("scope", s.scope().name());
        if (p.departmentId() != null) f.put("department", directory.departments(user.organizationId()).stream()
                .filter(d -> d.id().equals(p.departmentId())).map(EmployeeDirectory.DepartmentRef::name).findFirst().orElse(p.departmentId().toString()));
        if (p.leaveTypeId() != null) f.put("leaveType", types.findById(p.leaveTypeId()).map(LeaveType::getCode).orElse("?"));
        if (p.status() != null) f.put("status", p.status());
        return f;
    }

    private static Map<String, Object> period(LocalDate from, LocalDate to) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("from", from.toString());
        m.put("to", to.toString());
        return m;
    }

    private List<LeaveType> activeTypes(UUID orgId, UUID filter) {
        return types.findByOrganizationIdOrderByCode(orgId).stream().filter(t -> filter == null || t.getId().equals(filter)).toList();
    }

    private ReportProvider provider(String id, String title, String description, List<String> params,
                                    BiFunction<CurrentUser, ReportParams, ReportResult> fn) {
        return new ReportProvider() {
            public String id() { return id; }
            public String moduleId() { return LeaveModule.ID; }
            public String title() { return title; }
            public String description() { return description; }
            public List<String> anyPermission() { return REPORT_PERMS; }
            public List<String> parameters() { return params; }
            public ReportResult run(CurrentUser user, ReportParams p) { return tx.execute(s -> fn.apply(user, p)); }
        };
    }

    private static BigDecimal r1(BigDecimal v) {
        return v.setScale(1, RoundingMode.HALF_UP);
    }

    // ------------------------------------------------------------------ reports

    @Bean
    public ReportProvider monthlyUtilizationReport() {
        return provider("leave.utilization.monthly", "Monthly leave utilization",
                "Approved chargeable leave days per month and leave type (days are counted in the month they fall in).",
                List.of("from", "to", "departmentId", "leaveTypeId", "scope"), (user, raw) -> {
                    LocalDate today = calendars.today(user.organizationId());
                    var ly = calendars.leaveYear(user.organizationId());
                    ReportParams p = raw.validated(ly.start(ly.of(today)), ly.end(ly.of(today)));
                    Scoped s = scope(user, p);
                    AbsenceIndex.Snapshot snap = absences.load(user.organizationId(), s.employees(), List.of(LeaveStatus.APPROVED),
                            p.from(), p.to(), p.leaveTypeId(), p.departmentId());
                    List<LeaveType> ts = activeTypes(user.organizationId(), p.leaveTypeId());
                    List<Map<String, Object>> rows = new ArrayList<>();
                    Map<String, Object> totals = new LinkedHashMap<>();
                    for (YearMonth m = YearMonth.from(p.from()); !m.isAfter(YearMonth.from(p.to())); m = m.plusMonths(1)) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("month", m.toString());
                        BigDecimal total = BigDecimal.ZERO;
                        for (LeaveType t : ts) {
                            final YearMonth month = m;
                            BigDecimal v = snap.days().stream().filter(d -> YearMonth.from(d.date()).equals(month) && d.type().getId().equals(t.getId()))
                                    .map(AbsenceIndex.AbsenceDay::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
                            row.put(t.getCode(), r1(v));
                            totals.merge(t.getCode(), r1(v), (a, b) -> ((BigDecimal) a).add((BigDecimal) b));
                            total = total.add(v);
                        }
                        row.put("total", r1(total));
                        totals.merge("total", r1(total), (a, b) -> ((BigDecimal) a).add((BigDecimal) b));
                        rows.add(row);
                    }
                    List<Column> cols = new ArrayList<>(List.of(Column.text("month", "Month")));
                    ts.forEach(t -> cols.add(Column.number(t.getCode(), t.getCode() + " days")));
                    cols.add(Column.number("total", "Total days"));
                    List<String> notes = new ArrayList<>();
                    if (snap.days().isEmpty()) notes.add("No approved leave was found for this period and scope.");
                    notes.add("Counts approved leave only; pending requests are excluded.");
                    return new ReportResult("leave.utilization.monthly", "Monthly leave utilization", period(p.from(), p.to()),
                            filters(user, s, p), cols, rows, totals, new Chart("stackedBar", "month", ts.stream().map(LeaveType::getCode).toList()),
                            notes, Instant.now());
                });
    }

    @Bean
    public ReportProvider departmentSummaryReport() {
        return provider("leave.department.summary", "Department leave summary",
                "Approved leave days by department and leave type, with headcount and days per employee.",
                List.of("from", "to", "leaveTypeId", "scope"), (user, raw) -> {
                    LocalDate today = calendars.today(user.organizationId());
                    ReportParams p = raw.validated(today.withDayOfMonth(1), today.withDayOfMonth(today.lengthOfMonth()));
                    Scoped s = scope(user, p);
                    AbsenceIndex.Snapshot snap = absences.load(user.organizationId(), s.employees(), List.of(LeaveStatus.APPROVED),
                            p.from(), p.to(), p.leaveTypeId(), null);
                    List<LeaveType> ts = activeTypes(user.organizationId(), p.leaveTypeId());
                    List<EmployeeRef> people = directory.all(user.organizationId(), true).stream()
                            .filter(e -> s.employees().map(ids -> ids.contains(e.id())).orElse(true)).toList();
                    Map<String, List<EmployeeRef>> byDept = people.stream()
                            .collect(Collectors.groupingBy(e -> Objects.requireNonNullElse(e.departmentName(), "Unassigned"), TreeMap::new, Collectors.toList()));
                    List<Map<String, Object>> rows = new ArrayList<>();
                    for (Map.Entry<String, List<EmployeeRef>> e : byDept.entrySet()) {
                        Set<UUID> ids = e.getValue().stream().map(EmployeeRef::id).collect(Collectors.toSet());
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("department", e.getKey());
                        row.put("headcount", e.getValue().size());
                        BigDecimal total = BigDecimal.ZERO;
                        for (LeaveType t : ts) {
                            BigDecimal v = snap.days().stream().filter(d -> ids.contains(d.request().getEmployeeId()) && d.type().getId().equals(t.getId()))
                                    .map(AbsenceIndex.AbsenceDay::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
                            row.put(t.getCode(), r1(v));
                            total = total.add(v);
                        }
                        row.put("total", r1(total));
                        row.put("perEmployee", e.getValue().isEmpty() ? BigDecimal.ZERO : total.divide(BigDecimal.valueOf(e.getValue().size()), 2, RoundingMode.HALF_UP));
                        rows.add(row);
                    }
                    List<Column> cols = new ArrayList<>(List.of(Column.text("department", "Department"), Column.number("headcount", "Active headcount")));
                    ts.forEach(t -> cols.add(Column.number(t.getCode(), t.getCode() + " days")));
                    cols.add(Column.number("total", "Total days"));
                    cols.add(Column.number("perEmployee", "Days per employee"));
                    List<String> notes = new ArrayList<>(List.of("Headcount is the current active headcount, not an average over the period.",
                            "Differences in usage describe patterns only and do not indicate causes."));
                    return new ReportResult("leave.department.summary", "Department leave summary", period(p.from(), p.to()),
                            filters(user, s, p), cols, rows, Map.of(), new Chart("stackedBar", "department", ts.stream().map(LeaveType::getCode).toList()),
                            notes, Instant.now());
                });
    }

    @Bean
    public ReportProvider statusSummaryReport() {
        return provider("leave.status.summary", "Request status summary",
                "Count of leave requests by status and leave type for requests starting in the period.",
                List.of("from", "to", "departmentId", "leaveTypeId", "scope"), (user, raw) -> {
                    LocalDate today = calendars.today(user.organizationId());
                    ReportParams p = raw.validated(today.withDayOfMonth(1), today.withDayOfMonth(today.lengthOfMonth()));
                    Scoped s = scope(user, p);
                    List<LeaveStatus> statuses = List.of(LeaveStatus.PENDING, LeaveStatus.APPROVED, LeaveStatus.REJECTED, LeaveStatus.CANCELLED);
                    AbsenceIndex.Snapshot snap = absences.load(user.organizationId(), s.employees(), statuses, p.from(), p.to(), p.leaveTypeId(), p.departmentId());
                    List<LeaveRequest> inPeriod = snap.requests().stream()
                            .filter(r -> !r.getStartDate().isBefore(p.from()) && !r.getStartDate().isAfter(p.to())).toList();
                    List<Map<String, Object>> rows = new ArrayList<>();
                    for (LeaveType t : activeTypes(user.organizationId(), p.leaveTypeId())) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("leaveType", t.getCode());
                        long total = 0;
                        for (LeaveStatus st : statuses) {
                            long c = inPeriod.stream().filter(r -> r.getLeaveTypeId().equals(t.getId()) && r.getStatus() == st).count();
                            row.put(st.name().toLowerCase(), c);
                            total += c;
                        }
                        row.put("total", total);
                        rows.add(row);
                    }
                    List<Column> cols = List.of(Column.text("leaveType", "Leave type"), Column.number("pending", "Pending"),
                            Column.number("approved", "Approved"), Column.number("rejected", "Rejected"),
                            Column.number("cancelled", "Cancelled"), Column.number("total", "Total"));
                    return new ReportResult("leave.status.summary", "Request status summary", period(p.from(), p.to()),
                            filters(user, s, p), cols, rows, Map.of("requests", inPeriod.size()),
                            new Chart("bar", "leaveType", List.of("pending", "approved", "rejected", "cancelled")),
                            List.of("Requests are grouped by their start date. Drafts are excluded."), Instant.now());
                });
    }

    @Bean
    public ReportProvider outstandingApprovalsReport() {
        return provider("leave.outstanding.approvals", "Outstanding approvals",
                "Pending requests with age and approval-SLA status.", List.of("departmentId", "leaveTypeId", "scope"), (user, raw) -> {
                    ReportParams p = raw.validated(null, null);
                    Scoped s = scope(user, p);
                    int sla = config.settings(user.organizationId()).getApprovalSlaHours();
                    Instant now = Instant.now();
                    List<LeaveRequest> pending = requests.findByOrganizationIdAndStatusOrderBySubmittedAtAsc(user.organizationId(), LeaveStatus.PENDING)
                            .stream().filter(r -> s.employees().map(ids -> ids.contains(r.getEmployeeId())).orElse(true))
                            .filter(r -> p.leaveTypeId() == null || p.leaveTypeId().equals(r.getLeaveTypeId())).toList();
                    Map<UUID, EmployeeRef> emps = directory.byIds(user.organizationId(), pending.stream().map(LeaveRequest::getEmployeeId).toList());
                    Map<UUID, LeaveType> typeMap = types.findByOrganizationIdOrderByCode(user.organizationId()).stream()
                            .collect(Collectors.toMap(LeaveType::getId, t -> t));
                    List<Map<String, Object>> rows = new ArrayList<>();
                    for (LeaveRequest r : pending) {
                        EmployeeRef e = emps.get(r.getEmployeeId());
                        if (p.departmentId() != null && (e == null || !p.departmentId().equals(e.departmentId()))) continue;
                        long age = r.getSubmittedAt() == null ? 0 : ChronoUnit.HOURS.between(r.getSubmittedAt(), now);
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("requestId", r.getId().toString());
                        row.put("employee", e == null ? "?" : e.fullName());
                        row.put("department", e == null ? null : e.departmentName());
                        row.put("approver", e == null ? null : e.managerName());
                        row.put("leaveType", typeMap.get(r.getLeaveTypeId()).getCode());
                        row.put("start", r.getStartDate().toString());
                        row.put("end", r.getEndDate().toString());
                        row.put("days", r.getChargeableDays());
                        row.put("ageHours", age);
                        row.put("slaBreached", age > sla ? "yes" : "no");
                        rows.add(row);
                    }
                    long breached = rows.stream().filter(r -> "yes".equals(r.get("slaBreached"))).count();
                    List<Column> cols = List.of(Column.text("employee", "Employee"), Column.text("department", "Department"),
                            Column.text("approver", "Manager"), Column.text("leaveType", "Type"), Column.date("start", "Start"),
                            Column.date("end", "End"), Column.number("days", "Days"), Column.number("ageHours", "Age (hours)"),
                            Column.text("slaBreached", "Over SLA (" + sla + "h)"));
                    return new ReportResult("leave.outstanding.approvals", "Outstanding approvals", Map.of("asOf", now.toString()),
                            filters(user, s, p), cols, rows, Map.of("pending", rows.size(), "overSla", breached), null,
                            rows.isEmpty() ? List.of("There are no pending requests in this scope.") : List.of(), now);
                });
    }

    @Bean
    public ReportProvider balanceReport() {
        return provider("leave.balances", "Leave balances",
                "Entitled, consumed, reserved and available days per employee and leave type for a leave year.",
                List.of("year", "departmentId", "leaveTypeId", "scope"), (user, raw) -> {
                    LocalDate today = calendars.today(user.organizationId());
                    ReportParams p = raw.validated(null, null);
                    var ly = calendars.leaveYear(user.organizationId());
                    int year = p.year() != null ? p.year() : ly.of(today);
                    Scoped s = scope(user, p);
                    List<EmployeeRef> people = directory.all(user.organizationId(), true).stream()
                            .filter(e -> s.employees().map(ids -> ids.contains(e.id())).orElse(true))
                            .filter(e -> p.departmentId() == null || p.departmentId().equals(e.departmentId()))
                            .sorted(Comparator.comparing(EmployeeRef::fullName)).toList();
                    if (people.size() > 2000) throw ApiException.unprocessable("REPORT_TOO_LARGE", "Narrow the report with a department filter");
                    List<Map<String, Object>> rows = new ArrayList<>();
                    LocalDate asOf = year == ly.of(today) ? today : ly.end(year);
                    for (EmployeeRef e : people) {
                        for (BalanceLedgerService.BalanceView b : ledger.balancesFor(user.organizationId(), e.id(), year, asOf)) {
                            if (p.leaveTypeId() != null && !p.leaveTypeId().equals(b.leaveTypeId())) continue;
                            Map<String, Object> row = new LinkedHashMap<>();
                            row.put("employee", e.fullName());
                            row.put("employeeCode", e.employeeCode());
                            row.put("department", e.departmentName());
                            row.put("leaveType", b.leaveTypeCode());
                            row.put("entitled", b.entitled());
                            row.put("consumed", b.consumed());
                            row.put("reserved", b.reserved());
                            row.put("available", b.available());
                            rows.add(row);
                        }
                    }
                    List<Column> cols = List.of(Column.text("employee", "Employee"), Column.text("employeeCode", "Code"),
                            Column.text("department", "Department"), Column.text("leaveType", "Type"), Column.number("entitled", "Entitled"),
                            Column.number("consumed", "Consumed"), Column.number("reserved", "Reserved (pending)"), Column.number("available", "Available"));
                    return new ReportResult("leave.balances", "Leave balances " + year, Map.of("year", year, "asOf", asOf.toString()),
                            filters(user, s, p), cols, rows, Map.of("employees", people.size()), null,
                            List.of("Balances are computed from the ledger, including accruals up to " + asOf + "."), Instant.now());
                });
    }

    @Bean
    public ReportProvider upcomingAbsencesReport() {
        return provider("leave.upcoming.absences", "Upcoming absences",
                "Approved and pending leave in the coming period for workforce planning.",
                List.of("from", "to", "departmentId", "leaveTypeId", "scope"), (user, raw) -> {
                    LocalDate today = calendars.today(user.organizationId());
                    ReportParams p = raw.validated(today, today.plusDays(13));
                    Scoped s = scope(user, p);
                    AbsenceIndex.Snapshot snap = absences.load(user.organizationId(), s.employees(),
                            List.of(LeaveStatus.APPROVED, LeaveStatus.PENDING), p.from(), p.to(), p.leaveTypeId(), p.departmentId());
                    List<Map<String, Object>> rows = new ArrayList<>();
                    for (LeaveRequest r : snap.requests()) {
                        EmployeeRef e = snap.employees().get(r.getEmployeeId());
                        BigDecimal inPeriod = snap.days().stream().filter(d -> d.request().getId().equals(r.getId()))
                                .map(AbsenceIndex.AbsenceDay::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("requestId", r.getId().toString());
                        row.put("employee", e == null ? "?" : e.fullName());
                        row.put("department", e == null ? null : e.departmentName());
                        row.put("leaveType", snap.types().get(r.getLeaveTypeId()).getCode());
                        row.put("start", r.getStartDate().toString());
                        row.put("end", r.getEndDate().toString());
                        row.put("daysInPeriod", inPeriod);
                        row.put("status", r.getStatus().name());
                        rows.add(row);
                    }
                    List<Column> cols = List.of(Column.text("employee", "Employee"), Column.text("department", "Department"),
                            Column.text("leaveType", "Type"), Column.date("start", "Start"), Column.date("end", "End"),
                            Column.number("daysInPeriod", "Working days in period"), Column.text("status", "Status"));
                    return new ReportResult("leave.upcoming.absences", "Upcoming absences", period(p.from(), p.to()),
                            filters(user, s, p), cols, rows, Map.of("requests", rows.size()), null,
                            rows.isEmpty() ? List.of("No approved or pending absences in this period.") : List.of("Pending requests may still be rejected."),
                            Instant.now());
                });
    }

    @Bean
    public ReportProvider periodComparisonReport() {
        return provider("leave.period.comparison", "Period comparison",
                "Approved leave days per type in the selected period compared with the preceding period of equal length (default: this quarter vs last).",
                List.of("from", "to", "departmentId", "scope"), (user, raw) -> {
                    LocalDate today = calendars.today(user.organizationId());
                    LocalDate qStart = today.with(IsoFields.DAY_OF_QUARTER, 1);
                    ReportParams p = raw.validated(qStart, qStart.plusMonths(3).minusDays(1));
                    Scoped s = scope(user, p);
                    long len = ChronoUnit.DAYS.between(p.from(), p.to()) + 1;
                    LocalDate prevTo = p.from().minusDays(1);
                    LocalDate prevFrom = prevTo.minusDays(len - 1);
                    if (raw.from() == null && raw.to() == null) {
                        prevFrom = qStart.minusMonths(3);
                        prevTo = qStart.minusDays(1);
                    }
                    AbsenceIndex.Snapshot cur = absences.load(user.organizationId(), s.employees(), List.of(LeaveStatus.APPROVED), p.from(), p.to(), null, p.departmentId());
                    AbsenceIndex.Snapshot prev = absences.load(user.organizationId(), s.employees(), List.of(LeaveStatus.APPROVED), prevFrom, prevTo, null, p.departmentId());
                    List<Map<String, Object>> rows = new ArrayList<>();
                    for (LeaveType t : activeTypes(user.organizationId(), null)) {
                        BigDecimal c = cur.days().stream().filter(d -> d.type().getId().equals(t.getId())).map(AbsenceIndex.AbsenceDay::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
                        BigDecimal pv = prev.days().stream().filter(d -> d.type().getId().equals(t.getId())).map(AbsenceIndex.AbsenceDay::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("leaveType", t.getCode());
                        row.put("current", r1(c));
                        row.put("previous", r1(pv));
                        row.put("change", r1(c.subtract(pv)));
                        row.put("changePercent", pv.signum() == 0 ? null : r1(c.subtract(pv).multiply(BigDecimal.valueOf(100)).divide(pv, 2, RoundingMode.HALF_UP)));
                        rows.add(row);
                    }
                    Map<String, Object> per = new LinkedHashMap<>(period(p.from(), p.to()));
                    per.put("previousFrom", prevFrom.toString());
                    per.put("previousTo", prevTo.toString());
                    List<Column> cols = List.of(Column.text("leaveType", "Leave type"), Column.number("current", "Current period"),
                            Column.number("previous", "Previous period"), Column.number("change", "Change (days)"), Column.number("changePercent", "Change %"));
                    List<String> notes = new ArrayList<>();
                    if (!p.to().isBefore(today)) notes.add("The current period is still in progress, so its totals are partial.");
                    notes.add("A change in usage is descriptive and does not by itself indicate a problem.");
                    return new ReportResult("leave.period.comparison", "Period comparison", per, filters(user, s, p), cols, rows,
                            Map.of(), new Chart("bar", "leaveType", List.of("previous", "current")), notes, Instant.now());
                });
    }
}
