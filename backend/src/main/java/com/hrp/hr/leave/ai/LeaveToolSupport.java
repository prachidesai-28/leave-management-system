package com.hrp.hr.leave.ai;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.domain.LeaveType;
import com.hrp.hr.leave.domain.LeaveTypeRepository;
import com.hrp.hr.leave.service.LeaveAccess;
import com.hrp.platform.ai.tools.ToolContext;
import com.hrp.platform.ai.tools.ToolInputs.InvalidToolInput;
import com.hrp.platform.security.CurrentUser;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/** Shared resolution helpers for leave AI tools. All lookups are scoped to what the user may see. */
@Component
public class LeaveToolSupport {

    private final EmployeeDirectory directory;
    private final LeaveTypeRepository types;
    private final LeaveAccess access;

    public LeaveToolSupport(EmployeeDirectory directory, LeaveTypeRepository types, LeaveAccess access) {
        this.directory = directory;
        this.types = types;
        this.access = access;
    }

    public LeaveType type(CurrentUser user, String codeOrName) {
        String v = codeOrName.trim();
        return types.findByOrganizationIdOrderByCode(user.organizationId()).stream()
                .filter(t -> t.getCode().equalsIgnoreCase(v) || t.getName().equalsIgnoreCase(v)
                        || t.getName().toLowerCase(Locale.ROOT).startsWith(v.toLowerCase(Locale.ROOT)))
                .findFirst().orElseThrow(() -> new InvalidToolInput("Unknown leave type '" + v + "'. Use one of "
                        + types.findByOrganizationIdOrderByCode(user.organizationId()).stream().map(LeaveType::getCode).toList()));
    }

    /** Resolves a person by employee code, email or (partial) name among employees the user may view. */
    public EmployeeRef employee(ToolContext ctx, String query) {
        CurrentUser user = ctx.user();
        String q = query.trim().toLowerCase(Locale.ROOT);
        Optional<Set<UUID>> readable = access.readableEmployees(user);
        List<EmployeeRef> candidates = directory.all(user.organizationId(), false).stream()
                .filter(e -> readable.map(s -> s.contains(e.id())).orElse(true))
                .filter(e -> e.employeeCode().equalsIgnoreCase(q) || e.email().equalsIgnoreCase(q)
                        || e.fullName().toLowerCase(Locale.ROOT).contains(q))
                .toList();
        if (candidates.isEmpty()) throw new InvalidToolInput("No employee you can access matches '" + query + "'");
        if (candidates.size() > 1) {
            Optional<EmployeeRef> exact = candidates.stream().filter(e -> e.fullName().equalsIgnoreCase(q)).findFirst();
            if (exact.isPresent()) return register(ctx, exact.get());
            throw new InvalidToolInput(candidates.size() + " employees match '" + query + "'; use the full name or employee code");
        }
        return register(ctx, candidates.get(0));
    }

    public EmployeeRef register(ToolContext ctx, EmployeeRef e) {
        ctx.sensitive(e.fullName());
        ctx.sensitive(e.email());
        ctx.sensitive(e.employeeCode());
        return e;
    }

    public LeaveAccess.Scope scope(CurrentUser user, Optional<String> requested) {
        return requested.map(LeaveAccess.Scope::valueOf).orElse(access.widestScope(user));
    }

    /** Parses relative period phrases used by the deterministic planner. */
    public static Optional<LocalDate[]> period(String m, LocalDate today) {
        if (m.contains("next week")) {
            LocalDate s = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY));
            return Optional.of(new LocalDate[]{s, s.plusDays(6)});
        }
        if (m.contains("this week")) {
            LocalDate s = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            return Optional.of(new LocalDate[]{s, s.plusDays(6)});
        }
        if (m.contains("last month") || m.contains("previous month")) {
            LocalDate s = today.minusMonths(1).withDayOfMonth(1);
            return Optional.of(new LocalDate[]{s, s.withDayOfMonth(s.lengthOfMonth())});
        }
        if (m.contains("next month")) {
            LocalDate s = today.plusMonths(1).withDayOfMonth(1);
            return Optional.of(new LocalDate[]{s, s.withDayOfMonth(s.lengthOfMonth())});
        }
        if (m.contains("this month") || m.contains("monthly")) {
            return Optional.of(new LocalDate[]{today.withDayOfMonth(1), today.withDayOfMonth(today.lengthOfMonth())});
        }
        if (m.contains("last quarter") || m.contains("previous quarter")) {
            LocalDate s = today.with(IsoFields.DAY_OF_QUARTER, 1).minusMonths(3);
            return Optional.of(new LocalDate[]{s, s.plusMonths(3).minusDays(1)});
        }
        if (m.contains("this quarter") || m.contains("current quarter")) {
            LocalDate s = today.with(IsoFields.DAY_OF_QUARTER, 1);
            return Optional.of(new LocalDate[]{s, s.plusMonths(3).minusDays(1)});
        }
        if (m.contains("today")) return Optional.of(new LocalDate[]{today, today});
        if (m.contains("this year")) return Optional.of(new LocalDate[]{today.withDayOfYear(1), today.withDayOfYear(today.lengthOfYear())});
        return Optional.empty();
    }
}
