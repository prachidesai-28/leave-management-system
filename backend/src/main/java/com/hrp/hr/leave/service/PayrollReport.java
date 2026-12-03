package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.LeaveModule;
import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.hr.leave.engine.WorkingCalendar;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.reporting.ReportParams;
import com.hrp.platform.reporting.ReportProvider;
import com.hrp.platform.reporting.ReportResult;
import com.hrp.platform.reporting.ReportResult.Column;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.Permissions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/**
 * Payroll input: for each employee employed in the period, working days, paid and unpaid (LWP) leave days,
 * days worked from home or on duty, and days encashed (by approval date). Organization-wide only. Export it as
 * CSV from the Reports page and load it into payroll.
 */
@Configuration
public class PayrollReport {

    public static final String ID = "leave.payroll";

    private final AbsenceIndex absences;
    private final EmployeeDirectory directory;
    private final CalendarService calendars;
    private final EncashmentRequestRepository encashments;
    private final WorkRequestRepository work;
    private final TransactionTemplate tx;

    public PayrollReport(AbsenceIndex absences, EmployeeDirectory directory, CalendarService calendars,
                         EncashmentRequestRepository encashments, WorkRequestRepository work, PlatformTransactionManager txManager) {
        this.absences = absences;
        this.directory = directory;
        this.calendars = calendars;
        this.encashments = encashments;
        this.work = work;
        this.tx = new TransactionTemplate(txManager);
        this.tx.setReadOnly(true);
    }

    @Bean
    public ReportProvider payrollReportProvider() {
        return new ReportProvider() {
            public String id() { return ID; }
            public String moduleId() { return LeaveModule.ID; }
            public String title() { return "Payroll leave summary (LWP)"; }
            public String description() {
                return "Per employee: working days, paid leave, unpaid leave (LWP), WFH and on-duty days, and days encashed. "
                        + "Defaults to the current month. Export as CSV for payroll.";
            }
            public List<String> anyPermission() { return List.of(Permissions.LEAVE_REPORT_ORG); }
            public List<String> parameters() { return List.of("from", "to", "departmentId"); }
            public ReportResult run(CurrentUser user, ReportParams p) { return tx.execute(s -> build(user, p)); }
        };
    }

    ReportResult build(CurrentUser user, ReportParams raw) {
        if (!user.has(Permissions.LEAVE_REPORT_ORG)) throw ApiException.forbidden("The payroll report needs organization-wide reporting access");
        UUID org = user.organizationId();
        YearMonth month = YearMonth.from(calendars.today(org));
        ReportParams p = raw.validated(month.atDay(1), month.atEndOfMonth());
        LocalDate from = p.from();
        LocalDate to = p.to();

        List<EmployeeRef> people = directory.all(org, false).stream()
                .filter(e -> p.departmentId() == null || p.departmentId().equals(e.departmentId()))
                .filter(e -> !e.joinDate().isAfter(to) && (e.exitDate() == null || !e.exitDate().isBefore(from)))
                .sorted(Comparator.comparing(EmployeeRef::employeeCode)).toList();
        Set<UUID> ids = new HashSet<>();
        people.forEach(e -> ids.add(e.id()));

        Map<UUID, BigDecimal> paid = new HashMap<>();
        Map<UUID, BigDecimal> unpaid = new HashMap<>();
        if (!ids.isEmpty()) {
            AbsenceIndex.Snapshot snap = absences.load(org, Optional.of(ids), List.of(LeaveStatus.APPROVED), from, to, null, p.departmentId());
            for (AbsenceIndex.AbsenceDay d : snap.days()) {
                if (d.date().isBefore(from) || d.date().isAfter(to)) continue;
                (d.type().isPaid() ? paid : unpaid).merge(d.employee().id(), d.amount(), BigDecimal::add);
            }
        }

        Map<String, WorkingCalendar> cals = new HashMap<>();
        WorkingCalendar orgCal = calendars.calendar(org, from, to);
        Map<UUID, BigDecimal> encashed = new HashMap<>();
        Instant fromI = from.atStartOfDay(orgCal.zone()).toInstant();
        Instant toI = to.plusDays(1).atStartOfDay(orgCal.zone()).toInstant();
        for (EncashmentRequest e : encashments.findApprovedBetween(org, fromI, toI)) encashed.merge(e.getEmployeeId(), e.getDays(), BigDecimal::add);

        Map<UUID, long[]> remote = new HashMap<>();
        if (!ids.isEmpty()) {
            for (WorkRequest w : work.findInRangeForEmployees(org, ids, List.of(WorkRequest.Status.APPROVED), from, to)) {
                EmployeeRef e = people.stream().filter(x -> x.id().equals(w.getEmployeeId())).findFirst().orElse(null);
                if (e == null) continue;
                WorkingCalendar cal = calendarFor(cals, org, from, to, e.location());
                LocalDate s = w.getStartDate().isBefore(from) ? from : w.getStartDate();
                LocalDate t = w.getEndDate().isAfter(to) ? to : w.getEndDate();
                long n = s.datesUntil(t.plusDays(1)).filter(cal::isWorkingDay).count();
                remote.computeIfAbsent(e.id(), k -> new long[2])[w.getKind() == WorkRequest.Kind.WFH ? 0 : 1] += n;
            }
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal tPaid = BigDecimal.ZERO, tUnpaid = BigDecimal.ZERO, tEnc = BigDecimal.ZERO;
        for (EmployeeRef e : people) {
            WorkingCalendar cal = calendarFor(cals, org, from, to, e.location());
            LocalDate s = e.joinDate().isAfter(from) ? e.joinDate() : from;
            LocalDate t = e.exitDate() != null && e.exitDate().isBefore(to) ? e.exitDate() : to;
            long working = s.datesUntil(t.plusDays(1)).filter(cal::isWorkingDay).count();
            BigDecimal pd = paid.getOrDefault(e.id(), BigDecimal.ZERO);
            BigDecimal ud = unpaid.getOrDefault(e.id(), BigDecimal.ZERO);
            BigDecimal en = encashed.getOrDefault(e.id(), BigDecimal.ZERO);
            long[] r = remote.getOrDefault(e.id(), new long[2]);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("employeeCode", e.employeeCode());
            row.put("employee", e.fullName());
            row.put("department", e.departmentName() == null ? "" : e.departmentName());
            row.put("location", e.location() == null ? "" : e.location());
            row.put("workingDays", working);
            row.put("paidLeave", pd.stripTrailingZeros());
            row.put("unpaidLeave", ud.stripTrailingZeros());
            row.put("payableDays", BigDecimal.valueOf(working).subtract(ud).max(BigDecimal.ZERO).stripTrailingZeros());
            row.put("wfhDays", r[0]);
            row.put("onDutyDays", r[1]);
            row.put("encashedDays", en.stripTrailingZeros());
            rows.add(row);
            tPaid = tPaid.add(pd);
            tUnpaid = tUnpaid.add(ud);
            tEnc = tEnc.add(en);
        }
        List<Column> cols = List.of(Column.text("employeeCode", "Code"), Column.text("employee", "Employee"), Column.text("department", "Department"),
                Column.text("location", "Location"), Column.number("workingDays", "Working days"), Column.number("paidLeave", "Paid leave"),
                Column.number("unpaidLeave", "Unpaid leave (LWP)"), Column.number("payableDays", "Payable working days"),
                Column.number("wfhDays", "WFH days"), Column.number("onDutyDays", "On-duty days"), Column.number("encashedDays", "Encashed days"));
        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("employees", people.size());
        totals.put("paidLeave", tPaid.stripTrailingZeros());
        totals.put("unpaidLeave", tUnpaid.stripTrailingZeros());
        totals.put("encashedDays", tEnc.stripTrailingZeros());
        Map<String, Object> period = new LinkedHashMap<>();
        period.put("from", from.toString());
        period.put("to", to.toString());
        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("scope", "ORG");
        if (p.departmentId() != null) filters.put("departmentId", p.departmentId().toString());
        List<String> notes = List.of(
                "Approved leave only. Leave days are counted on the dates they fall in; half days and hourly leave count as fractions.",
                "Payable working days = working days in the period (from join date / until exit date) minus unpaid leave.",
                "Encashed days are counted in the period their encashment was approved.");
        return new ReportResult(ID, "Payroll leave summary (LWP)", period, filters, cols, rows, totals, null, notes, Instant.now());
    }

    private WorkingCalendar calendarFor(Map<String, WorkingCalendar> cache, UUID org, LocalDate from, LocalDate to, String location) {
        String key = location == null ? "" : location.toLowerCase(Locale.ROOT);
        return cache.computeIfAbsent(key, k -> calendars.calendar(org, from, to, k.isEmpty() ? null : location));
    }
}
