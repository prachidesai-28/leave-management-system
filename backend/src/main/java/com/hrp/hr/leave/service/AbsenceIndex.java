package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.hr.leave.engine.LeaveCalculator;
import com.hrp.hr.leave.engine.WorkingCalendar;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/**
 * Expands leave requests into per-day charged absences using the deterministic calculator.
 * Shared by reports, calendars, staffing analysis and AI tools so they all use identical figures.
 */
@Service
public class AbsenceIndex {

    private final LeaveRequestRepository requests;
    private final LeaveTypeRepository types;
    private final LeavePolicyRepository policies;
    private final CalendarService calendars;
    private final EmployeeDirectory directory;

    public AbsenceIndex(LeaveRequestRepository requests, LeaveTypeRepository types, LeavePolicyRepository policies,
                        CalendarService calendars, EmployeeDirectory directory) {
        this.requests = requests;
        this.types = types;
        this.policies = policies;
        this.calendars = calendars;
        this.directory = directory;
    }

    public record AbsenceDay(LeaveRequest request, EmployeeRef employee, LeaveType type, LocalDate date, BigDecimal amount,
                             boolean firstHalf, boolean secondHalf) {}

    public record Snapshot(List<LeaveRequest> requests, List<AbsenceDay> days, Map<UUID, EmployeeRef> employees,
                           Map<UUID, LeaveType> types, WorkingCalendar calendar) {}

    /**
     * @param employeeScope empty = whole organization
     */
    @Transactional(readOnly = true)
    public Snapshot load(UUID orgId, Optional<Set<UUID>> employeeScope, Collection<LeaveStatus> statuses, LocalDate from, LocalDate to,
                         UUID leaveTypeId, UUID departmentId) {
        List<LeaveRequest> found = employeeScope
                .map(ids -> ids.isEmpty() ? List.<LeaveRequest>of() : requests.findInRangeForEmployees(orgId, ids, statuses, from, to))
                .orElseGet(() -> requests.findInRange(orgId, statuses, from, to));
        Map<UUID, LeaveType> typeMap = new HashMap<>();
        types.findByOrganizationIdOrderByCode(orgId).forEach(t -> typeMap.put(t.getId(), t));
        Set<UUID> empIds = new HashSet<>();
        found.forEach(r -> empIds.add(r.getEmployeeId()));
        Map<UUID, EmployeeRef> employees = directory.byIds(orgId, empIds);

        List<LeaveRequest> filtered = found.stream()
                .filter(r -> leaveTypeId == null || leaveTypeId.equals(r.getLeaveTypeId()))
                .filter(r -> departmentId == null || (employees.get(r.getEmployeeId()) != null
                        && departmentId.equals(employees.get(r.getEmployeeId()).departmentId())))
                .toList();

        LocalDate calFrom = filtered.stream().map(LeaveRequest::getStartDate).min(LocalDate::compareTo).orElse(from);
        LocalDate calTo = filtered.stream().map(LeaveRequest::getEndDate).max(LocalDate::compareTo).orElse(to);
        LocalDate windowFrom = calFrom.isBefore(from) ? calFrom : from;
        LocalDate windowTo = calTo.isAfter(to) ? calTo : to;
        Map<String, WorkingCalendar> byLocation = new HashMap<>();

        Map<UUID, Boolean> countNonWorking = new HashMap<>();
        List<AbsenceDay> days = new ArrayList<>();
        for (LeaveRequest r : filtered) {
            boolean cnw = r.getPolicyId() != null && countNonWorking.computeIfAbsent(r.getPolicyId(),
                    id -> policies.findById(id).map(LeavePolicy::isCountNonWorkingDays).orElse(false));
            EmployeeRef who = employees.get(r.getEmployeeId());
            String location = who == null || who.location() == null ? "" : who.location().trim().toLowerCase(java.util.Locale.ROOT);
            WorkingCalendar cal = byLocation.computeIfAbsent(location,
                    l -> calendars.calendar(orgId, windowFrom, windowTo, l.isEmpty() ? null : l));
            LeaveCalculator.Calculation calc = r.getHours() != null
                    ? LeaveCalculator.hourly(r.getStartDate(), r.getChargeableDays(), cal, cnw)
                    : LeaveCalculator.calculate(r.getStartDate(), r.getEndDate(), r.getStartPortion(), r.getEndPortion(), cal, cnw);
            for (LeaveCalculator.DayCharge d : calc.days()) {
                if (d.date().isBefore(from) || d.date().isAfter(to) || d.charged().signum() == 0) continue;
                days.add(new AbsenceDay(r, employees.get(r.getEmployeeId()), typeMap.get(r.getLeaveTypeId()), d.date(), d.charged(),
                        d.firstHalf(), d.secondHalf()));
            }
        }
        return new Snapshot(filtered, days, employees, typeMap, calendars.calendar(orgId, from, to));
    }
}
