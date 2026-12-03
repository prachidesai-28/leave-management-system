package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.hr.leave.engine.LeaveCalculator;
import com.hrp.hr.leave.engine.WorkingCalendar;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Evaluates every configured policy rule for a proposed or pending request. The same evaluation backs
 * the application form preview, submission, approval re-validation, the approval assistant and the
 * AI "why is this invalid" explanation, so all of them agree.
 */
@Service
public class LeaveValidationService {

    public enum Mode { PREVIEW, SUBMIT, APPROVAL }

    public enum CheckStatus { PASS, WARN, FAIL }

    public record PolicyCheck(String code, CheckStatus status, String message) {
        public boolean blocking() { return status == CheckStatus.FAIL; }
    }

    public record YearBalance(int year, BigDecimal requested, BigDecimal availableBefore, BigDecimal availableAfter) {}

    public record Evaluation(LeaveCalculator.Calculation calculation, LeavePolicy policy, List<PolicyCheck> checks,
                             List<YearBalance> balances, boolean documentRequired, boolean documentAttached) {
        public boolean valid() { return checks.stream().noneMatch(PolicyCheck::blocking); }
        public List<PolicyCheck> failures() { return checks.stream().filter(PolicyCheck::blocking).toList(); }
    }

    private final CalendarService calendars;
    private final PolicyResolver policies;
    private final LeaveRequestRepository requests;
    private final LeaveBalanceRepository balances;
    private final BalanceLedgerService ledger;

    public LeaveValidationService(CalendarService calendars, PolicyResolver policies, LeaveRequestRepository requests,
                                  LeaveBalanceRepository balances, BalanceLedgerService ledger) {
        this.calendars = calendars;
        this.policies = policies;
        this.requests = requests;
        this.balances = balances;
        this.ledger = ledger;
    }

    /** Why an hourly request is invalid, or null. */
    static String hourlyError(LeaveType type, LocalDate start, LocalDate end, DayPortion sp, DayPortion ep, BigDecimal hours, BigDecimal hoursPerDay) {
        if (!type.isAllowHourly()) return type.getName() + " cannot be taken by the hour";
        if (!start.equals(end)) return "Hourly leave is for a single day";
        if (sp != DayPortion.FULL || ep != DayPortion.FULL) return "Choose hours or a half day, not both";
        if (hours.remainder(LeaveCalculator.HALF).signum() != 0) return "Hours must be in steps of 0.5";
        if (hours.signum() <= 0 || hours.compareTo(hoursPerDay) >= 0) {
            return "Hourly leave must be less than a full working day (" + hoursPerDay.stripTrailingZeros().toPlainString() + " hours)";
        }
        return null;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Evaluation evaluate(UUID orgId, EmployeeRef emp, LeaveType type, LocalDate start, LocalDate end,
                               DayPortion sp, DayPortion ep, UUID existingRequestId, boolean documentAttached, Mode mode) {
        return evaluate(orgId, emp, type, start, end, sp, ep, null, existingRequestId, documentAttached, mode);
    }

    /** @param hours hours of an hourly (short) leave on one day; null for day-based leave */
    @Transactional(propagation = Propagation.MANDATORY)
    public Evaluation evaluate(UUID orgId, EmployeeRef emp, LeaveType type, LocalDate start, LocalDate end,
                               DayPortion sp, DayPortion ep, BigDecimal hours, UUID existingRequestId, boolean documentAttached, Mode mode) {
        List<PolicyCheck> checks = new ArrayList<>();
        LocalDate today = calendars.today(orgId);

        Optional<String> portionError = LeaveCalculator.validatePortions(start, end, sp, ep);
        if (portionError.isPresent()) {
            checks.add(fail("DATES_VALID", portionError.get()));
            return new Evaluation(null, null, checks, List.of(), false, documentAttached);
        }
        if (hours != null) {
            String hourError = hourlyError(type, start, end, sp, ep, hours, calendars.hoursPerDay(orgId));
            if (hourError != null) {
                checks.add(fail("HOURS_VALID", hourError));
                return new Evaluation(null, null, checks, List.of(), false, documentAttached);
            }
        }
        checks.add(pass("DATES_VALID", hours != null ? "Date and hours are valid" : "Dates and day portions are valid"));

        if (!type.isActive()) checks.add(fail("LEAVE_TYPE_ACTIVE", type.getName() + " is not currently offered"));
        if (!type.eligibleFor(emp.gender())) {
            checks.add(fail("ELIGIBLE", type.getName() + " is offered only to " + type.getEligibleGender().toLowerCase(Locale.ROOT) + " employees"));
        }

        Optional<LeavePolicy> policyOpt = policies.effectiveOn(type.getId(), start);
        if (policyOpt.isEmpty()) {
            checks.add(fail("POLICY_EXISTS", "No " + type.getName() + " policy is in effect on " + start));
            return new Evaluation(null, null, checks, List.of(), false, documentAttached);
        }
        LeavePolicy policy = policyOpt.get();
        checks.add(pass("POLICY_EXISTS", type.getName() + " policy v" + policy.getVersionNo() + " (effective " + policy.getEffectiveFrom() + ") applies"));

        if ((sp != DayPortion.FULL || ep != DayPortion.FULL) && !type.isAllowHalfDay()) {
            checks.add(fail("HALF_DAY_ALLOWED", type.getName() + " cannot be taken as half days"));
        }

        WorkingCalendar cal = calendars.calendar(orgId, start, end, emp.location());
        LeaveCalculator.Calculation calc = hours != null
                ? LeaveCalculator.hourly(start, LeaveCalculator.hoursToDays(hours, calendars.hoursPerDay(orgId)), cal, policy.isCountNonWorkingDays())
                : LeaveCalculator.calculate(start, end, sp, ep, cal, policy.isCountNonWorkingDays());

        if (calc.chargeableDays().signum() == 0) {
            checks.add(fail("CHARGEABLE_DAYS", "The selected dates fall entirely on non-working days or holidays"));
        } else {
            checks.add(pass("CHARGEABLE_DAYS", (hours != null ? hours.stripTrailingZeros().toPlainString() + " hour(s) = " : "")
                    + calc.chargeableDays().stripTrailingZeros().toPlainString() + " chargeable day(s)"
                    + (calc.nonWorkingDaysExcluded() > 0 ? "; " + calc.nonWorkingDaysExcluded() + " weekend/holiday day(s) excluded" : "")));
        }

        if (!type.isPaid() && calc.chargeableDays().signum() > 0) {
            checks.add(warn("UNPAID", calc.chargeableDays().stripTrailingZeros().toPlainString()
                    + " day(s) of " + type.getName() + " are unpaid and will be deducted from salary"));
        }

        // Employment status and dates
        if (!emp.active()) checks.add(fail("EMPLOYEE_ACTIVE", "The employee record is inactive"));
        if (start.isBefore(emp.joinDate())) checks.add(fail("EMPLOYMENT_DATES", "Leave cannot start before the join date " + emp.joinDate()));
        if (emp.exitDate() != null && end.isAfter(emp.exitDate())) checks.add(fail("EMPLOYMENT_DATES", "Leave cannot extend past the exit date " + emp.exitDate()));

        if (mode != Mode.APPROVAL) {
            if (start.isBefore(today)) {
                if (!policy.isAllowBackdated()) checks.add(fail("NOT_BACKDATED", type.getName() + " cannot be requested for past dates"));
                else if (ChronoUnit.DAYS.between(start, today) > 60) checks.add(fail("NOT_BACKDATED", "Backdated requests are limited to the last 60 days"));
                else checks.add(warn("NOT_BACKDATED", "This request includes past dates (permitted by policy)"));
            }
            long notice = ChronoUnit.DAYS.between(today, start);
            if (policy.getMinNoticeDays() > 0 && notice < policy.getMinNoticeDays() && !start.isBefore(today)) {
                checks.add(fail("MIN_NOTICE", type.getName() + " requires at least " + policy.getMinNoticeDays()
                        + " day(s) notice; this request gives " + Math.max(0, notice)));
            }
        }

        if (policy.getMaxConsecutiveDays() != null && calc.chargeableDays().compareTo(policy.getMaxConsecutiveDays()) > 0) {
            checks.add(fail("MAX_CONSECUTIVE", "At most " + policy.getMaxConsecutiveDays().stripTrailingZeros().toPlainString()
                    + " chargeable day(s) of " + type.getName() + " can be taken in one request"));
        }

        // Overlap with the employee's other pending/approved requests (half-day aware)
        List<LeaveRequest> others = requests.findOverlapping(emp.id(), start, end, List.of(LeaveStatus.PENDING, LeaveStatus.APPROVED));
        List<LeaveCalculator.DayCharge> mine = LeaveCalculator.occupation(start, end, sp, ep);
        for (LeaveRequest other : others) {
            if (other.getId().equals(existingRequestId)) continue;
            if (LeaveCalculator.overlaps(mine, LeaveCalculator.occupation(other.getStartDate(), other.getEndDate(), other.getStartPortion(), other.getEndPortion()))) {
                checks.add(fail("NO_OVERLAP", "Overlaps your " + other.getStatus().name().toLowerCase() + " request for "
                        + other.getStartDate() + (other.getEndDate().equals(other.getStartDate()) ? "" : " to " + other.getEndDate())));
                break;
            }
        }

        // Balance sufficiency per leave year
        List<YearBalance> yearBalances = new ArrayList<>();
        boolean insufficient = false;
        for (Map.Entry<Integer, BigDecimal> e : calc.byYear().entrySet()) {
            int year = e.getKey();
            // Next year's entitlement is credited provisionally (from its first day) so year-end requests can be validated.
            LocalDate yearStart = cal.leaveYear().start(year);
            if (year <= cal.leaveYear().of(today) + 1) ledger.ensureAllocations(orgId, emp, type, year, yearStart.isAfter(today) ? yearStart : today);
            BigDecimal available = balances.findByEmployeeIdAndLeaveTypeIdAndYear(emp.id(), type.getId(), year)
                    .map(LeaveBalance::available).orElse(BigDecimal.ZERO);
            if (existingRequestId != null && ledger.hasPosting(reservationKey(existingRequestId, year))
                    && !ledger.hasPosting(releaseKey(existingRequestId, year))) {
                // Already reserved by this request: that amount is part of what it may consume.
                available = available.add(e.getValue());
            }
            yearBalances.add(new YearBalance(year, e.getValue(), available, available.subtract(e.getValue())));
            if (available.compareTo(e.getValue()) < 0 && !policy.isAllowNegative()) insufficient = true;
        }
        if (insufficient) {
            YearBalance first = yearBalances.stream().filter(y -> y.availableAfter().signum() < 0).findFirst().orElse(yearBalances.get(0));
            checks.add(fail("SUFFICIENT_BALANCE", "Insufficient " + type.getCode() + " balance for " + cal.leaveYear().label(first.year()) + ": "
                    + first.availableBefore().stripTrailingZeros().toPlainString() + " available, "
                    + first.requested().stripTrailingZeros().toPlainString() + " requested"));
        } else if (!yearBalances.isEmpty()) {
            checks.add(pass("SUFFICIENT_BALANCE", "Sufficient balance"));
        }
        if (calc.byYear().size() > 1) {
            checks.add(warn("YEAR_BOUNDARY", "This request spans leave years; days are charged to each year's balance separately"));
        }

        boolean documentRequired = policy.getDocumentRequiredAfterDays() != null
                && calc.chargeableDays().compareTo(policy.getDocumentRequiredAfterDays()) > 0;
        if (documentRequired) {
            String msg = "A supporting document is required for " + type.getName() + " longer than "
                    + policy.getDocumentRequiredAfterDays().stripTrailingZeros().toPlainString() + " day(s)";
            if (documentAttached) checks.add(pass("DOCUMENT_REQUIRED", "Required supporting document attached"));
            else if (mode == Mode.APPROVAL) checks.add(fail("DOCUMENT_REQUIRED", msg + "; none is attached yet"));
            else checks.add(warn("DOCUMENT_REQUIRED", msg + ". Attach it after submitting; approval is blocked until it is attached."));
        }

        return new Evaluation(calc, policy, checks, yearBalances, documentRequired, documentAttached);
    }

    static String reservationKey(UUID requestId, int year) { return "RES:" + requestId + ":" + year; }
    static String releaseKey(UUID requestId, int year) { return "RESREL:" + requestId + ":" + year; }

    private static PolicyCheck pass(String code, String msg) { return new PolicyCheck(code, CheckStatus.PASS, msg); }
    private static PolicyCheck warn(String code, String msg) { return new PolicyCheck(code, CheckStatus.WARN, msg); }
    private static PolicyCheck fail(String code, String msg) { return new PolicyCheck(code, CheckStatus.FAIL, msg); }
}
