package com.hrp.hr.leave.web;

import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.hr.leave.service.AbsenceIndex;
import com.hrp.hr.leave.service.LeaveAccess;
import com.hrp.hr.leave.service.StaffingConflictService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

@RestController
@RequestMapping("/api/v1/leave")
public class LeaveCalendarController {

    private final AbsenceIndex absences;
    private final LeaveAccess access;
    private final HolidayRepository holidays;
    private final CalendarService calendars;
    private final StaffingConflictService staffing;
    private final LeaveTypeRepository types;
    private final CurrentUserProvider users;

    public LeaveCalendarController(AbsenceIndex absences, LeaveAccess access, HolidayRepository holidays, CalendarService calendars,
                                   StaffingConflictService staffing, LeaveTypeRepository types, CurrentUserProvider users) {
        this.absences = absences;
        this.access = access;
        this.holidays = holidays;
        this.calendars = calendars;
        this.staffing = staffing;
        this.types = types;
        this.users = users;
    }

    public record CalendarEntry(UUID requestId, UUID employeeId, String employeeName, String departmentName, String leaveTypeCode,
                                String color, LocalDate startDate, LocalDate endDate, DayPortion startPortion, DayPortion endPortion,
                                String status, boolean own) {}

    public record HolidayView(UUID id, LocalDate date, String name, String location) {
        public static HolidayView of(com.hrp.hr.leave.domain.Holiday h) {
            return new HolidayView(h.getId(), h.getDate(), h.getName(), h.getLocation());
        }
    }

    public record CalendarView(LocalDate from, LocalDate to, String scope, List<CalendarEntry> entries, List<HolidayView> holidays,
                               List<String> workingDays, String timezone, LocalDate today) {}

    public record LeaveTypeView(UUID id, String code, String name, String description, String color, boolean allowHalfDay,
                                boolean medical, boolean active, long version, boolean paid, String eligibleGender,
                                boolean generalPurpose, boolean allowHourly) {}

    @GetMapping("/calendar")
    public CalendarView calendar(@RequestParam(defaultValue = "SELF") LeaveAccess.Scope scope,
                                 @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                 @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                 @RequestParam(required = false) UUID departmentId,
                                 @RequestParam(required = false) UUID leaveTypeId,
                                 @RequestParam(defaultValue = "true") boolean includePending) {
        CurrentUser user = users.get();
        if (to.isBefore(from) || ChronoUnit.DAYS.between(from, to) > 92) throw ApiException.badRequest("INVALID_RANGE", "Choose a range of up to 93 days");
        if (scope == LeaveAccess.Scope.TEAM && !user.hasAny(Permissions.LEAVE_CALENDAR_TEAM, Permissions.LEAVE_CALENDAR_ORG)) {
            throw ApiException.forbidden("You do not have access to the team calendar");
        }
        if (scope == LeaveAccess.Scope.ORG && !user.has(Permissions.LEAVE_CALENDAR_ORG)) {
            throw ApiException.forbidden("You do not have access to the organization calendar");
        }
        Optional<Set<UUID>> ids = access.employeesForScope(user, scope);
        if (scope == LeaveAccess.Scope.TEAM && user.employeeId() != null) {
            Set<UUID> withSelf = new HashSet<>(ids.orElse(Set.of()));
            withSelf.add(user.employeeId());
            ids = Optional.of(withSelf);
        }
        List<LeaveStatus> statuses = includePending ? List.of(LeaveStatus.APPROVED, LeaveStatus.PENDING) : List.of(LeaveStatus.APPROVED);
        AbsenceIndex.Snapshot snap = absences.load(user.organizationId(), ids, statuses, from, to, leaveTypeId, departmentId);
        List<CalendarEntry> entries = snap.requests().stream().map(r -> {
            var e = snap.employees().get(r.getEmployeeId());
            LeaveType t = snap.types().get(r.getLeaveTypeId());
            return new CalendarEntry(r.getId(), r.getEmployeeId(), e == null ? "?" : e.fullName(), e == null ? null : e.departmentName(),
                    t.getCode(), t.getColor(), r.getStartDate(), r.getEndDate(), r.getStartPortion(), r.getEndPortion(),
                    r.getStatus().name(), r.getEmployeeId().equals(user.employeeId()));
        }).toList();
        var cal = snap.calendar();
        return new CalendarView(from, to, scope.name(), entries,
                holidays.findByOrganizationIdAndDateBetweenOrderByDate(user.organizationId(), from, to).stream()
                        .map(HolidayView::of).toList(),
                cal.workingDays().stream().sorted().map(Enum::name).toList(), cal.zone().getId(), calendars.today(user.organizationId()));
    }

    @GetMapping("/holidays")
    public List<HolidayView> holidays(@RequestParam(required = false) Integer year) {
        CurrentUser user = users.get();
        int y = year != null ? year : calendars.today(user.organizationId()).getYear();
        return holidays.findByOrganizationIdAndDateBetweenOrderByDate(user.organizationId(), LocalDate.of(y, 1, 1), LocalDate.of(y, 12, 31))
                .stream().map(HolidayView::of).toList();
    }

    @GetMapping("/types")
    public List<LeaveTypeView> types() {
        CurrentUser user = users.get();
        boolean all = user.has(Permissions.LEAVE_CONFIG_MANAGE);
        return types.findByOrganizationIdOrderByCode(user.organizationId()).stream().filter(t -> all || t.isActive())
                .map(t -> new LeaveTypeView(t.getId(), t.getCode(), t.getName(), t.getDescription(), t.getColor(), t.isAllowHalfDay(),
                        t.isMedical(), t.isActive(), t.getVersion(), t.isPaid(), t.getEligibleGender(), t.isGeneralPurpose(),
                        t.isAllowHourly())).toList();
    }

    @GetMapping("/staffing")
    public StaffingConflictService.Summary staffing(@RequestParam(defaultValue = "TEAM") LeaveAccess.Scope scope,
                                                    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                    @RequestParam(defaultValue = "true") boolean includePending,
                                                    @RequestParam(required = false) UUID departmentId) {
        return staffing.analyze(users.get(), scope, from, to, includePending, departmentId);
    }
}
