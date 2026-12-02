package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.hr.leave.engine.LeaveCalculator;
import com.hrp.hr.leave.engine.WorkingCalendar;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.security.CurrentUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Deterministic staffing analysis: compares actual absence counts with configured thresholds.
 * It measures headcount coverage only; it never infers productivity, behaviour or medical severity.
 */
@Service
public class StaffingConflictService {

    private final AbsenceIndex absences;
    private final EmployeeDirectory directory;
    private final StaffingRuleRepository rules;
    private final CalendarService calendars;
    private final LeaveAccess access;

    public StaffingConflictService(AbsenceIndex absences, EmployeeDirectory directory, StaffingRuleRepository rules,
                                   CalendarService calendars, LeaveAccess access) {
        this.absences = absences;
        this.directory = directory;
        this.rules = rules;
        this.calendars = calendars;
        this.access = access;
    }

    public record GroupDay(LocalDate date, String groupId, String groupName, int headcount, BigDecimal absent,
                           BigDecimal absentPercent, BigDecimal present, BigDecimal thresholdPercent, Integer minPresent,
                           boolean conflict, String explanation, List<String> absentEmployees) {}

    public record Summary(LocalDate from, LocalDate to, String scope, boolean includesPending, List<GroupDay> conflicts,
                          List<GroupDay> overlaps, List<String> notes) {}

    @Transactional(readOnly = true)
    public Summary analyze(CurrentUser user, LeaveAccess.Scope scope, LocalDate from, LocalDate to, boolean includePending, UUID departmentId) {
        if (to.isBefore(from) || ChronoUnit.DAYS.between(from, to) > 92) throw ApiException.badRequest("INVALID_RANGE", "Choose a range of up to 93 days");
        if (scope == LeaveAccess.Scope.SELF) throw ApiException.forbidden("Staffing analysis requires team or organization access");
        Optional<Set<UUID>> employeeScope = access.employeesForScope(user, scope);
        List<LeaveStatus> statuses = includePending ? List.of(LeaveStatus.APPROVED, LeaveStatus.PENDING) : List.of(LeaveStatus.APPROVED);
        AbsenceIndex.Snapshot snap = absences.load(user.organizationId(), employeeScope, statuses, from, to, null, departmentId);
        Map<String, Group> groups = groups(user, scope, employeeScope, departmentId);
        return compute(user.organizationId(), snap, groups, from, to, includePending, scope.name());
    }

    /** Impact of one request on its group, counting the request itself as absent. */
    @Transactional(readOnly = true)
    public List<GroupDay> impactOf(CurrentUser user, LeaveRequest request) {
        EmployeeRef emp = directory.find(user.organizationId(), request.getEmployeeId()).orElseThrow();
        Map<String, Group> groups = new LinkedHashMap<>();
        if (emp.departmentId() != null) {
            List<EmployeeRef> members = directory.all(user.organizationId(), true).stream()
                    .filter(e -> emp.departmentId().equals(e.departmentId())).toList();
            groups.put(emp.departmentId().toString(), new Group(emp.departmentId().toString(),
                    Objects.requireNonNullElse(emp.departmentName(), "Department"), members, emp.departmentId()));
        } else {
            return List.of();
        }
        List<LeaveStatus> statuses = List.of(LeaveStatus.APPROVED, LeaveStatus.PENDING);
        AbsenceIndex.Snapshot snap = absences.load(user.organizationId(), Optional.empty(), statuses, request.getStartDate(),
                request.getEndDate(), null, emp.departmentId());
        Summary s = compute(user.organizationId(), snap, groups, request.getStartDate(), request.getEndDate(), true, "REQUEST");
        // Department-wide counts are shown to approvers, but names only to users with organization-wide leave access.
        boolean names = user.has(com.hrp.platform.security.Permissions.LEAVE_ORG_READ);
        return s.overlaps().stream().map(d -> new GroupDay(d.date(), d.groupId(), d.groupName(), d.headcount(), d.absent(),
                d.absentPercent(), d.present(), d.thresholdPercent(), d.minPresent(), d.conflict(), d.explanation(),
                names ? d.absentEmployees() : List.of())).toList();
    }

    private record Group(String id, String name, List<EmployeeRef> members, UUID departmentId) {}

    private Map<String, Group> groups(CurrentUser user, LeaveAccess.Scope scope, Optional<Set<UUID>> employeeScope, UUID departmentId) {
        Map<String, Group> groups = new LinkedHashMap<>();
        List<EmployeeRef> all = directory.all(user.organizationId(), true);
        if (scope == LeaveAccess.Scope.TEAM) {
            Set<UUID> ids = employeeScope.orElse(Set.of());
            List<EmployeeRef> team = all.stream().filter(e -> ids.contains(e.id()) && !e.id().equals(user.employeeId())).toList();
            UUID dept = directory.find(user.organizationId(), user.employeeId()).map(EmployeeRef::departmentId).orElse(null);
            groups.put("team", new Group("team", "My team", team, dept));
        } else {
            Map<UUID, List<EmployeeRef>> byDept = all.stream().filter(e -> e.departmentId() != null)
                    .filter(e -> departmentId == null || departmentId.equals(e.departmentId()))
                    .collect(Collectors.groupingBy(EmployeeRef::departmentId));
            byDept.forEach((dept, members) -> groups.put(dept.toString(),
                    new Group(dept.toString(), members.get(0).departmentName(), members, dept)));
        }
        return groups;
    }

    private Summary compute(UUID orgId, AbsenceIndex.Snapshot snap, Map<String, Group> groups, LocalDate from, LocalDate to,
                            boolean includePending, String scopeName) {
        WorkingCalendar cal = snap.calendar();
        List<StaffingRule> activeRules = rules.findByOrganizationId(orgId).stream().filter(StaffingRule::isActive).toList();
        StaffingRule orgDefault = activeRules.stream().filter(r -> r.getDepartmentId() == null).findFirst().orElse(null);
        List<GroupDay> conflicts = new ArrayList<>();
        List<GroupDay> overlaps = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        if (activeRules.isEmpty()) notes.add("No staffing rules are configured; overlaps are shown without thresholds.");

        for (Group g : groups.values()) {
            Set<UUID> memberIds = g.members().stream().map(EmployeeRef::id).collect(Collectors.toSet());
            StaffingRule rule = activeRules.stream().filter(r -> g.departmentId() != null && g.departmentId().equals(r.getDepartmentId()))
                    .findFirst().orElse(orgDefault);
            for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
                if (!cal.isWorkingDay(d)) continue;
                final LocalDate day = d;
                int headcount = (int) g.members().stream().filter(e -> e.employedOn(day)).count();
                if (headcount == 0) continue;
                List<AbsenceIndex.AbsenceDay> absent = snap.days().stream()
                        .filter(a -> a.date().equals(day) && memberIds.contains(a.request().getEmployeeId())).toList();
                if (absent.isEmpty()) continue;
                BigDecimal absentCount = absent.stream().map(a -> a.amount().compareTo(LeaveCalculator.ONE) >= 0 ? BigDecimal.ONE : LeaveCalculator.HALF)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                BigDecimal pct = absentCount.multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(headcount), 1, RoundingMode.HALF_UP);
                BigDecimal present = BigDecimal.valueOf(headcount).subtract(absentCount);
                boolean breach = false;
                List<String> why = new ArrayList<>();
                if (rule != null) {
                    if (pct.compareTo(rule.getMaxAbsentPercent()) > 0) {
                        breach = true;
                        why.add(pct.stripTrailingZeros().toPlainString() + "% absent exceeds the " + rule.getMaxAbsentPercent().stripTrailingZeros().toPlainString() + "% threshold");
                    }
                    if (rule.getMinPresent() != null && present.compareTo(BigDecimal.valueOf(rule.getMinPresent())) < 0) {
                        breach = true;
                        why.add(present.stripTrailingZeros().toPlainString() + " present is below the minimum of " + rule.getMinPresent());
                    }
                }
                List<String> names = absent.stream().map(a -> a.employee() == null ? "Employee" : a.employee().fullName()
                        + (a.request().getStatus() == LeaveStatus.PENDING ? " (pending)" : "")).distinct().sorted().toList();
                GroupDay gd = new GroupDay(day, g.id(), g.name(), headcount, absentCount, pct, present,
                        rule == null ? null : rule.getMaxAbsentPercent(), rule == null ? null : rule.getMinPresent(), breach,
                        breach ? String.join("; ", why) : absentCount.stripTrailingZeros().toPlainString() + " of " + headcount + " absent",
                        names);
                if (breach) conflicts.add(gd);
                if (absent.size() >= 2 || breach) overlaps.add(gd);
            }
        }
        conflicts.sort(Comparator.comparing(GroupDay::date));
        overlaps.sort(Comparator.comparing(GroupDay::date));
        return new Summary(from, to, scopeName, includePending, conflicts, overlaps, notes);
    }
}
