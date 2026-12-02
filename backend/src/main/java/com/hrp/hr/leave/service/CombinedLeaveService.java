package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.hr.leave.engine.LeaveCalculator;
import com.hrp.hr.leave.engine.LeaveCalculator.Segment;
import com.hrp.hr.leave.engine.WorkingCalendar;
import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Combined leave: one continuous absence split across several leave types, for example 2 CL + 2 EL +
 * 4 ML = 8 working days in a row. Each part becomes an ordinary leave request (same rules, same
 * approver); the parts share a group id and are submitted all together or not at all.
 */
@Service
public class CombinedLeaveService {

    public static final int MAX_PARTS = 6;

    private final LeaveRequestService requestService;
    private final LeaveValidationService validation;
    private final LeaveRequestRepository requests;
    private final LeaveTypeRepository types;
    private final BalanceLedgerService ledger;
    private final PolicyResolver policies;
    private final CalendarService calendars;
    private final EmployeeDirectory directory;
    private final AuditService audit;

    public CombinedLeaveService(LeaveRequestService requestService, LeaveValidationService validation, LeaveRequestRepository requests,
                                LeaveTypeRepository types, BalanceLedgerService ledger, PolicyResolver policies, CalendarService calendars,
                                EmployeeDirectory directory, AuditService audit) {
        this.requestService = requestService;
        this.validation = validation;
        this.requests = requests;
        this.types = types;
        this.ledger = ledger;
        this.policies = policies;
        this.calendars = calendars;
        this.directory = directory;
        this.audit = audit;
    }

    public record Part(UUID leaveTypeId, int days) {}

    public record PartPlan(UUID leaveTypeId, String code, String name, String color, int days, LocalDate startDate, LocalDate endDate,
                           BigDecimal availableBefore, BigDecimal availableAfter, boolean valid, List<LeaveValidationService.PolicyCheck> checks) {}

    /** @param suggested true when the server chose the split (no parts were sent) */
    public record Plan(LocalDate startDate, LocalDate endDate, int workingDays, int plannedDays, boolean suggested, boolean valid,
                       List<PartPlan> parts, List<String> notes) {}

    /** Shows how the dates would be split. Without parts, suggests a split that spreads the absence over the employee's leave types. */
    @Transactional
    public Plan preview(CurrentUser user, LocalDate start, LocalDate end, List<Part> parts) {
        CurrentUserProvider.require(user, Permissions.LEAVE_SELF);
        EmployeeRef emp = self(user);
        checkDates(start, end);
        WorkingCalendar cal = calendars.calendar(user.organizationId(), start, end);
        int workingDays = LeaveCalculator.workingDays(start, end, cal).size();
        List<String> notes = new ArrayList<>();
        if (workingDays == 0) return new Plan(start, end, 0, 0, false, false, List.of(), List.of("These dates contain no working days."));

        boolean suggested = parts == null || parts.isEmpty();
        List<Part> chosen = suggested ? suggest(user, emp, start, workingDays, notes) : parts;
        if (chosen.isEmpty()) return new Plan(start, end, workingDays, 0, true, false, List.of(), notes);
        Map<UUID, LeaveType> byId = checkParts(user, chosen);

        int planned = chosen.stream().mapToInt(Part::days).sum();
        Map<UUID, BigDecimal> available = available(user, emp, start.getYear());
        List<PartPlan> out = new ArrayList<>();
        if (planned != workingDays) {
            notes.add("Your dates cover " + workingDays + " working day(s) but the parts add up to " + planned + ".");
            for (Part p : chosen) {
                LeaveType t = byId.get(p.leaveTypeId());
                BigDecimal before = available.getOrDefault(t.getId(), BigDecimal.ZERO);
                out.add(new PartPlan(t.getId(), t.getCode(), t.getName(), t.getColor(), p.days(), null, null, before,
                        before.subtract(BigDecimal.valueOf(p.days())), false, List.of()));
            }
            return new Plan(start, end, workingDays, planned, suggested, false, out, notes);
        }

        List<Segment> segments = LeaveCalculator.splitWorkingDays(start, end, cal, chosen.stream().map(Part::days).toList());
        boolean valid = true;
        for (int i = 0; i < chosen.size(); i++) {
            LeaveType t = byId.get(chosen.get(i).leaveTypeId());
            Segment s = segments.get(i);
            LeaveValidationService.Evaluation e = validation.evaluate(user.organizationId(), emp, t, s.start(), s.end(),
                    DayPortion.FULL, DayPortion.FULL, null, false, LeaveValidationService.Mode.PREVIEW);
            BigDecimal before = available.getOrDefault(t.getId(), BigDecimal.ZERO);
            BigDecimal after = e.balances().isEmpty() ? before.subtract(BigDecimal.valueOf(s.workingDays()))
                    : e.balances().get(e.balances().size() - 1).availableAfter();
            valid &= e.valid();
            out.add(new PartPlan(t.getId(), t.getCode(), t.getName(), t.getColor(), s.workingDays(), s.start(), s.end(), before, after,
                    e.valid(), e.checks()));
        }
        return new Plan(start, end, workingDays, planned, suggested, valid, out, notes);
    }

    /** Submits every part as its own leave request in one transaction: if any part breaks a rule, nothing is submitted. */
    @Transactional
    public List<LeaveRequest> submit(CurrentUser user, LocalDate start, LocalDate end, List<Part> parts, String reason, String idempotencyKey) {
        CurrentUserProvider.require(user, Permissions.LEAVE_SELF);
        EmployeeRef emp = self(user);
        checkDates(start, end);
        if (parts == null || parts.size() < 2) throw ApiException.badRequest("COMBINED_TOO_FEW_PARTS", "Pick at least two leave types; for one type use the normal form");
        Map<UUID, LeaveType> byId = checkParts(user, parts);
        String key = idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.trim();
        if (key != null && key.length() > 90) throw ApiException.badRequest("INVALID_IDEMPOTENCY_KEY", "Idempotency key is too long");
        ledger.lockEmployee(emp.id());
        if (key != null) {
            Optional<LeaveRequest> first = requests.findByEmployeeIdAndIdempotencyKey(emp.id(), key + ":1");
            if (first.isPresent() && first.get().getCombinedGroupId() != null) {
                return requests.findByOrganizationIdAndCombinedGroupIdOrderByStartDate(user.organizationId(), first.get().getCombinedGroupId());
            }
        }
        WorkingCalendar cal = calendars.calendar(user.organizationId(), start, end);
        List<Segment> segments;
        try {
            segments = LeaveCalculator.splitWorkingDays(start, end, cal, parts.stream().map(Part::days).toList());
        } catch (IllegalArgumentException e) {
            throw ApiException.unprocessable("COMBINED_DAYS_MISMATCH", e.getMessage());
        }
        UUID groupId = UUID.randomUUID();
        List<LeaveRequest> out = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            LeaveType t = byId.get(parts.get(i).leaveTypeId());
            Segment s = segments.get(i);
            LeaveRequest r;
            try {
                r = requestService.submit(user, new LeaveRequestService.RequestInput(t.getId(), s.start(), s.end(), DayPortion.FULL,
                        DayPortion.FULL, reason), key == null ? null : key + ":" + (i + 1));
            } catch (ApiException e) {
                // Name the part that failed; the whole combined request is rolled back.
                throw new ApiException(e.getStatus(), e.getCode(), "Part " + (i + 1) + " (" + t.getCode() + ", " + s.start() + " to " + s.end()
                        + "): " + e.getMessage(), e.getFieldErrors(), e.getDetails());
            }
            r.setCombinedGroupId(groupId);
            out.add(requests.save(r));
        }
        audit.record(user, "leave.request.combined", "leave_request_group", groupId, Map.of("parts", parts.size(),
                "workingDays", segments.stream().mapToInt(Segment::workingDays).sum()));
        return out;
    }

    /**
     * Spreads the absence over the employee's leave types: every type gets an equal share first, then
     * the remaining days go to leave that would otherwise lapse at year end (no carry-forward), largest
     * balance first. Each share is capped by the balance, the policy's longest stretch and notice rules.
     * Medical leave is never suggested.
     */
    List<Part> suggest(CurrentUser user, EmployeeRef emp, LocalDate start, int workingDays, List<String> notes) {
        Map<UUID, BigDecimal> available = available(user, emp, start.getYear());
        LocalDate today = calendars.today(user.organizationId());
        record Candidate(LeaveType type, int cap, boolean lapses, BigDecimal available) {}
        List<Candidate> candidates = new ArrayList<>();
        for (LeaveType t : types.findByOrganizationIdAndActiveTrueOrderByCode(user.organizationId())) {
            if (t.isMedical()) continue;
            Optional<LeavePolicy> policy = policies.effectiveOn(t.getId(), start);
            if (policy.isEmpty()) continue;
            LeavePolicy p = policy.get();
            if (ChronoUnit.DAYS.between(today, start) < p.getMinNoticeDays()) continue;
            int cap = available.getOrDefault(t.getId(), BigDecimal.ZERO).setScale(0, RoundingMode.FLOOR).intValue();
            if (p.getMaxConsecutiveDays() != null) cap = Math.min(cap, p.getMaxConsecutiveDays().setScale(0, RoundingMode.FLOOR).intValue());
            if (cap < 1) continue;
            boolean lapses = p.getCarryForwardMax() != null && p.getCarryForwardMax().signum() == 0;
            candidates.add(new Candidate(t, cap, lapses, available.getOrDefault(t.getId(), BigDecimal.ZERO)));
        }
        if (candidates.isEmpty()) {
            notes.add("No leave type has enough balance or notice for these dates.");
            return List.of();
        }
        Map<UUID, Integer> share = new LinkedHashMap<>();
        int left = workingDays;
        int even = workingDays / candidates.size();
        for (Candidate c : candidates) {
            int n = Math.min(even, c.cap());
            share.put(c.type().getId(), n);
            left -= n;
        }
        List<Candidate> byPriority = new ArrayList<>(candidates);
        byPriority.sort(Comparator.comparing((Candidate c) -> !c.lapses()).thenComparing(Candidate::available, Comparator.reverseOrder()));
        for (Candidate c : byPriority) {
            if (left == 0) break;
            int room = c.cap() - share.get(c.type().getId());
            int n = Math.min(room, left);
            share.merge(c.type().getId(), n, Integer::sum);
            left -= n;
        }
        if (left > 0) {
            notes.add("Your balances cover " + (workingDays - left) + " of " + workingDays + " working days; shorten the dates or adjust the parts.");
        } else {
            notes.add("Suggested: an even share of each leave type, with the extra days taken from leave that would lapse at year end.");
        }
        List<Part> out = new ArrayList<>();
        for (Candidate c : candidates) {
            int n = share.get(c.type().getId());
            if (n > 0) out.add(new Part(c.type().getId(), n));
        }
        return out;
    }

    private Map<UUID, BigDecimal> available(CurrentUser user, EmployeeRef emp, int year) {
        Map<UUID, BigDecimal> out = new HashMap<>();
        for (BalanceLedgerService.BalanceView b : ledger.balancesFor(user.organizationId(), emp.id(), year, calendars.today(user.organizationId()))) {
            out.put(b.leaveTypeId(), b.available());
        }
        return out;
    }

    private Map<UUID, LeaveType> checkParts(CurrentUser user, List<Part> parts) {
        if (parts.size() > MAX_PARTS) throw ApiException.badRequest("COMBINED_TOO_MANY_PARTS", "Use at most " + MAX_PARTS + " leave types");
        Map<UUID, LeaveType> byId = new LinkedHashMap<>();
        for (Part p : parts) {
            if (p.leaveTypeId() == null || p.days() < 1) throw ApiException.badRequest("COMBINED_INVALID_PART", "Every part needs a leave type and at least one day");
            LeaveType t = types.findById(p.leaveTypeId()).filter(x -> x.getOrganizationId().equals(user.organizationId()) && x.isActive())
                    .orElseThrow(() -> ApiException.badRequest("INVALID_LEAVE_TYPE", "Leave type not found"));
            if (byId.put(t.getId(), t) != null) throw ApiException.badRequest("COMBINED_DUPLICATE_TYPE", "Each leave type can appear only once");
        }
        return byId;
    }

    private static void checkDates(LocalDate start, LocalDate end) {
        if (start == null || end == null || end.isBefore(start)) throw ApiException.badRequest("INVALID_DATES", "End date must be on or after the start date");
        if (ChronoUnit.DAYS.between(start, end) >= LeaveCalculator.MAX_SPAN_DAYS) {
            throw ApiException.badRequest("INVALID_DATES", "A combined leave can span at most " + LeaveCalculator.MAX_SPAN_DAYS + " days");
        }
    }

    private EmployeeRef self(CurrentUser user) {
        if (user.employeeId() == null) throw ApiException.forbidden("No employee profile is linked to your account");
        return directory.find(user.organizationId(), user.employeeId()).orElseThrow(() -> ApiException.notFound("Employee profile"));
    }
}
