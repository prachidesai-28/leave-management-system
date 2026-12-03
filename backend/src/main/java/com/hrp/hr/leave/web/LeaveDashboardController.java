package com.hrp.hr.leave.web;

import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.hr.leave.service.*;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Role-aware dashboard built entirely from live data. Sections are present only when the user may see them. */
@RestController
@RequestMapping("/api/v1/leave/dashboard")
public class LeaveDashboardController {

    private final CurrentUserProvider users;
    private final CalendarService calendars;
    private final BalanceLedgerService ledger;
    private final LeaveRequestRepository requests;
    private final LeaveRequestService requestService;
    private final HolidayRepository holidays;
    private final AbsenceIndex absences;
    private final LeaveAccess access;
    private final StaffingConflictService staffing;
    private final LeaveExceptionRepository exceptions;
    private final LeaveConfigService config;
    private final LeaveViews views;
    private final com.hrp.hr.employees.api.EmployeeDirectory directory;

    public LeaveDashboardController(CurrentUserProvider users, CalendarService calendars, BalanceLedgerService ledger,
                                    LeaveRequestRepository requests, LeaveRequestService requestService, HolidayRepository holidays,
                                    AbsenceIndex absences, LeaveAccess access, StaffingConflictService staffing,
                                    LeaveExceptionRepository exceptions, LeaveConfigService config, LeaveViews views,
                                    com.hrp.hr.employees.api.EmployeeDirectory directory) {
        this.directory = directory;
        this.users = users;
        this.calendars = calendars;
        this.ledger = ledger;
        this.requests = requests;
        this.requestService = requestService;
        this.holidays = holidays;
        this.absences = absences;
        this.access = access;
        this.staffing = staffing;
        this.exceptions = exceptions;
        this.config = config;
        this.views = views;
    }

    public record EmployeeSection(List<BalanceLedgerService.BalanceView> balances, List<LeaveViews.RequestView> pending,
                                  List<LeaveViews.RequestView> upcoming, List<LeaveViews.RequestView> recentDecisions,
                                  List<LeaveCalendarController.HolidayView> upcomingHolidays) {}

    public record ManagerSection(int pendingApprovals, List<LeaveViews.RequestView> oldestPending, List<String> outToday,
                                 int upcomingAbsences14d, int staffingConflicts14d, int teamSize) {}

    public record HrSection(int orgPending, int overSla, Map<String, Long> openExceptionsBySeverity, int outToday,
                            Map<String, BigDecimal> approvedDaysThisMonth, int approvalSlaHours) {}

    public record Dashboard(LocalDate today, int year, EmployeeSection employee, ManagerSection manager, HrSection hr,
                            LocalDate leaveYearStart, LocalDate leaveYearEnd, String leaveYearLabel) {}

    @GetMapping
    @Transactional
    public Dashboard dashboard() {
        CurrentUser user = users.get();
        LocalDate today = calendars.today(user.organizationId());
        var ly = calendars.leaveYear(user.organizationId());
        EmployeeSection emp = null;
        if (user.employeeId() != null && user.has(Permissions.LEAVE_SELF)) {
            String myLocation = directory.find(user.organizationId(), user.employeeId()).map(e -> e.location()).orElse(null);
            List<LeaveRequest> mine = requests.findByEmployeeIdAndOrganizationIdAndStatusInOrderByCreatedAtDesc(user.employeeId(),
                    user.organizationId(), EnumSet.allOf(LeaveStatus.class), PageRequest.of(0, 100)).getContent();
            List<LeaveRequest> pending = mine.stream().filter(r -> r.getStatus() == LeaveStatus.PENDING).toList();
            List<LeaveRequest> upcoming = mine.stream().filter(r -> r.getStatus() == LeaveStatus.APPROVED && !r.getEndDate().isBefore(today))
                    .sorted(Comparator.comparing(LeaveRequest::getStartDate)).limit(5).toList();
            List<LeaveRequest> decided = mine.stream().filter(r -> r.getDecidedAt() != null)
                    .sorted(Comparator.comparing(LeaveRequest::getDecidedAt).reversed()).limit(5).toList();
            emp = new EmployeeSection(ledger.balancesFor(user.organizationId(), user.employeeId(), ly.of(today), today),
                    views.requests(user, pending), views.requests(user, upcoming), views.requests(user, decided),
                    holidays.findByOrganizationIdAndDateBetweenOrderByDate(user.organizationId(), today, today.plusDays(90)).stream()
                            .filter(h -> CalendarService.appliesTo(h, myLocation))
                            .limit(6).map(LeaveCalendarController.HolidayView::of).toList());
        }

        ManagerSection mgr = null;
        if (user.hasAny(Permissions.LEAVE_TEAM_DECIDE, Permissions.LEAVE_TEAM_READ) && user.employeeId() != null) {
            List<LeaveRequest> pending = requestService.pendingForApprover(user);
            Optional<Set<UUID>> team = access.employeesForScope(user, LeaveAccess.Scope.TEAM);
            AbsenceIndex.Snapshot todaySnap = absences.load(user.organizationId(), team, List.of(LeaveStatus.APPROVED), today, today, null, null);
            AbsenceIndex.Snapshot next = absences.load(user.organizationId(), team, List.of(LeaveStatus.APPROVED), today, today.plusDays(13), null, null);
            int conflicts = staffing.analyze(user, LeaveAccess.Scope.TEAM, today, today.plusDays(13), true, null).conflicts().size();
            mgr = new ManagerSection(pending.size(), views.requests(user, pending.stream().limit(5).toList()),
                    todaySnap.days().stream().map(d -> d.employee() == null ? "?" : d.employee().fullName()).distinct().sorted().toList(),
                    next.requests().size(), conflicts, team.map(Set::size).orElse(0));
        }

        HrSection hr = null;
        if (user.has(Permissions.LEAVE_ORG_READ)) {
            int sla = config.settings(user.organizationId()).getApprovalSlaHours();
            List<LeaveRequest> orgPending = requests.findByOrganizationIdAndStatusOrderBySubmittedAtAsc(user.organizationId(), LeaveStatus.PENDING);
            Instant now = Instant.now();
            int overSla = (int) orgPending.stream().filter(r -> r.getSubmittedAt() != null && ChronoUnit.HOURS.between(r.getSubmittedAt(), now) > sla).count();
            Map<String, Long> bySeverity = new LinkedHashMap<>();
            for (LeaveException.Severity s : List.of(LeaveException.Severity.HIGH, LeaveException.Severity.MEDIUM, LeaveException.Severity.LOW)) bySeverity.put(s.name(), 0L);
            if (user.has(Permissions.LEAVE_EXCEPTION_MANAGE)) {
                exceptions.findByOrganizationIdAndStatusIn(user.organizationId(), List.of(LeaveException.Status.OPEN, LeaveException.Status.ACKNOWLEDGED))
                        .forEach(e -> bySeverity.merge(e.getSeverity().name(), 1L, Long::sum));
            }
            AbsenceIndex.Snapshot todaySnap = absences.load(user.organizationId(), Optional.empty(), List.of(LeaveStatus.APPROVED), today, today, null, null);
            AbsenceIndex.Snapshot month = absences.load(user.organizationId(), Optional.empty(), List.of(LeaveStatus.APPROVED),
                    today.withDayOfMonth(1), today.withDayOfMonth(today.lengthOfMonth()), null, null);
            Map<String, BigDecimal> byType = new TreeMap<>();
            month.types().values().forEach(t -> byType.put(t.getCode(), BigDecimal.ZERO));
            month.days().forEach(d -> byType.merge(d.type().getCode(), d.amount(), BigDecimal::add));
            hr = new HrSection(orgPending.size(), overSla, bySeverity,
                    (int) todaySnap.days().stream().map(d -> d.request().getEmployeeId()).distinct().count(), byType, sla);
        }
        return new Dashboard(today, ly.of(today), emp, mgr, hr, ly.start(ly.of(today)), ly.end(ly.of(today)), ly.label(ly.of(today)));
    }
}
