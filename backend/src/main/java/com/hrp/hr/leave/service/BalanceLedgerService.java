package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.LeaveModule;
import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.hr.leave.engine.LeaveCalculator;
import com.hrp.hr.leave.engine.LeaveYear;
import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.events.EventPublisher;
import com.hrp.platform.security.CurrentUser;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/**
 * The leave balance engine. All balance changes are ledger postings made under a row lock with a
 * unique idempotency key, so retries and concurrent requests can never double-credit or double-deduct.
 */
@Service
public class BalanceLedgerService {

    private static final List<TxType> CONSUMPTION_TYPES = List.of(TxType.CONSUMPTION, TxType.CONSUMPTION_REVERSAL);

    private final LeaveBalanceRepository balances;
    private final LeaveBalanceTransactionRepository ledger;
    private final LeaveTypeRepository types;
    private final PolicyResolver policies;
    private final EmployeeDirectory directory;
    private final AuditService audit;
    private final EventPublisher events;
    private final EntityManager em;
    private final Clock clock;
    private final CalendarService calendars;

    public BalanceLedgerService(LeaveBalanceRepository balances, LeaveBalanceTransactionRepository ledger, LeaveTypeRepository types,
                                PolicyResolver policies, EmployeeDirectory directory, AuditService audit, EventPublisher events,
                                EntityManager em, Clock clock, CalendarService calendars) {
        this.calendars = calendars;
        this.balances = balances;
        this.ledger = ledger;
        this.types = types;
        this.policies = policies;
        this.directory = directory;
        this.audit = audit;
        this.events = events;
        this.em = em;
        this.clock = clock;
    }

    public record BalanceView(UUID leaveTypeId, String leaveTypeCode, String leaveTypeName, String color, int year,
                              BigDecimal entitled, BigDecimal consumed, BigDecimal reserved, BigDecimal available,
                              Integer policyVersion, String accrualMethod, boolean lapsesAtYearEnd, boolean medical, boolean paid,
                              boolean generalPurpose) {}

    /** Serializes all leave mutations for one employee (submission, decision, cancellation, adjustment). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockEmployee(UUID employeeId) {
        em.createNativeQuery("select pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .setParameter("key", "hrp.leave.employee:" + employeeId).getSingleResult();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public LeaveBalance lock(UUID orgId, UUID employeeId, UUID leaveTypeId, int year) {
        balances.insertIfAbsent(UUID.randomUUID(), orgId, employeeId, leaveTypeId, year);
        LeaveBalance b = balances.findForUpdate(employeeId, leaveTypeId, year).orElseThrow();
        em.refresh(b);
        return b;
    }

    /**
     * Posts a ledger entry. Returns false (and changes nothing) if an entry with the same idempotency key exists.
     * Caller must hold the balance lock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean post(LeaveBalance balance, TxType type, BigDecimal amount, LocalDate effectiveDate, UUID requestId,
                        String reason, String idempotencyKey, UUID actorUserId) {
        if (amount.signum() == 0) return false;
        if (ledger.existsByIdempotencyKey(idempotencyKey)) return false;
        ledger.save(new LeaveBalanceTransaction(balance.getOrganizationId(), balance.getId(), type,
                amount.setScale(2, RoundingMode.HALF_UP), effectiveDate, requestId, reason, idempotencyKey, actorUserId, clock.instant()));
        balance.apply(type, amount);
        balances.save(balance);
        return true;
    }

    public boolean hasPosting(String idempotencyKey) {
        return ledger.existsByIdempotencyKey(idempotencyKey);
    }

    /**
     * Idempotently credits allocations, accruals, carry-forward and expiry up to {@code asOf}.
     * Safe to call repeatedly (balance reads, submissions, nightly job).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void ensureAllocations(UUID orgId, EmployeeRef emp, LeaveType type, int year, LocalDate asOf) {
        LeaveYear ly = calendars.leaveYear(orgId);
        LocalDate yearStart = ly.start(year);
        LocalDate yearEnd = ly.end(year);
        if (emp.joinDate().isAfter(yearEnd)) return;
        if (emp.exitDate() != null && emp.exitDate().isBefore(yearStart)) return;

        if (year > ly.of(emp.joinDate())) ensureCore(orgId, ly, emp, type, year - 1, asOf, false);
        ensureCore(orgId, ly, emp, type, year, asOf, true);
    }

    private void ensureCore(UUID orgId, LeaveYear ly, EmployeeRef emp, LeaveType type, int year, LocalDate asOf, boolean includeCarryForward) {
        LocalDate yearStart = ly.start(year);
        if (asOf.isBefore(yearStart)) return;
        if (ly.of(emp.joinDate()) > year) return;
        if (emp.exitDate() != null && ly.of(emp.exitDate()) < year) return;
        Optional<LeavePolicy> yearPolicy = policies.forYear(type.getId(), ly, year);
        if (yearPolicy.isEmpty()) return;
        LeaveBalance balance = lock(orgId, emp.id(), type.getId(), year);
        LeavePolicy policy = yearPolicy.get();

        if (policy.getAccrualMethod() == AccrualMethod.UPFRONT) {
            BigDecimal amount = policy.getAnnualAllocation();
            LocalDate effective = yearStart;
            if (ly.of(emp.joinDate()) == year && policy.isProrateOnJoin()) {
                int months = monthsEmployedFromJoin(emp.joinDate(), ly.end(year));
                amount = roundToHalf(policy.getAnnualAllocation().multiply(BigDecimal.valueOf(months)).divide(BigDecimal.valueOf(12), 4, RoundingMode.HALF_UP));
                effective = emp.joinDate();
            }
            post(balance, TxType.ALLOCATION, amount, effective, null, "Annual allocation (policy v" + policy.getVersionNo() + ")",
                    "ALLOC:" + emp.id() + ":" + type.getId() + ":" + year, null);
        } else {
            YearMonth last = YearMonth.from(asOf).isAfter(ly.lastMonth(year)) ? ly.lastMonth(year) : YearMonth.from(asOf);
            for (YearMonth m = ly.firstMonth(year); !m.isAfter(last); m = m.plusMonths(1)) {
                int index = ly.monthIndex(m, year);
                LocalDate mid = m.atDay(15);
                if (!emp.joinDate().isAfter(mid) && (emp.exitDate() == null || !emp.exitDate().isBefore(mid))) {
                    LeavePolicy monthPolicy = policies.effectiveOn(type.getId(), m.atDay(1)).orElse(policy);
                    if (monthPolicy.getAccrualMethod() != AccrualMethod.MONTHLY) continue;
                    BigDecimal annual = monthPolicy.getAnnualAllocation();
                    // Cumulative rounding so twelve monthly credits sum exactly to the annual allocation.
                    BigDecimal upTo = annual.multiply(BigDecimal.valueOf(index)).divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP);
                    BigDecimal before = annual.multiply(BigDecimal.valueOf(index - 1)).divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP);
                    post(balance, TxType.ACCRUAL, upTo.subtract(before), m.atDay(1), null,
                            "Monthly accrual " + m + " (policy v" + monthPolicy.getVersionNo() + ")",
                            "ACCRUAL:" + emp.id() + ":" + type.getId() + ":" + m, null);
                }
            }
        }

        // Carry-forward is only computed once the new year has actually started, so late prior-year activity is included.
        if (includeCarryForward && policy.getCarryForwardMax().signum() > 0 && ly.of(emp.joinDate()) < year
                && !LocalDate.now(clock).isBefore(yearStart)) {
            String cfKey = "CF:" + emp.id() + ":" + type.getId() + ":" + year;
            if (!ledger.existsByIdempotencyKey(cfKey)) {
                Optional<LeaveBalance> prior = balances.findByEmployeeIdAndLeaveTypeIdAndYear(emp.id(), type.getId(), year - 1);
                if (prior.isPresent()) {
                    BigDecimal unused = prior.get().available().max(BigDecimal.ZERO).min(policy.getCarryForwardMax());
                    if (unused.signum() > 0) {
                        post(balance, TxType.CARRY_FORWARD, unused, yearStart, null,
                                "Carry-forward from " + ly.label(year - 1) + " (cap " + policy.getCarryForwardMax() + ")", cfKey, null);
                    }
                }
            }
            Integer months = policy.getCarryForwardExpiryMonths();
            if (months != null) {
                LocalDate expiry = yearStart.plusMonths(months);
                String expKey = "CFEXP:" + emp.id() + ":" + type.getId() + ":" + year;
                if (!asOf.isBefore(expiry) && ledger.existsByIdempotencyKey(cfKey) && !ledger.existsByIdempotencyKey(expKey)) {
                    BigDecimal carried = ledger.sumByTypes(balance.getId(), List.of(TxType.CARRY_FORWARD));
                    BigDecimal usedBefore = ledger.sumByTypesBefore(balance.getId(), CONSUMPTION_TYPES, expiry);
                    BigDecimal unusedCarried = carried.subtract(usedBefore).max(BigDecimal.ZERO);
                    if (unusedCarried.signum() > 0) {
                        post(balance, TxType.EXPIRY, unusedCarried.negate(), expiry, null,
                                "Unused carry-forward expired on " + expiry, expKey, null);
                    }
                }
            }
        }
    }

    /** Months credited for a mid-year joiner in a calendar leave year: the join month counts if joining on or before the 15th. */
    static int monthsEmployedFromJoin(LocalDate join) {
        return monthsEmployedFromJoin(join, LocalDate.of(join.getYear(), 12, 31));
    }

    /** Months from the join month to the leave year's last month; the join month counts if joining on or before the 15th. */
    static int monthsEmployedFromJoin(LocalDate join, LocalDate yearEnd) {
        int months = (int) YearMonth.from(join).until(YearMonth.from(yearEnd), java.time.temporal.ChronoUnit.MONTHS) + 1;
        if (join.getDayOfMonth() > 15) months--;
        return Math.max(0, Math.min(12, months));
    }

    static BigDecimal roundToHalf(BigDecimal v) {
        return v.multiply(BigDecimal.valueOf(2)).setScale(0, RoundingMode.HALF_UP).divide(BigDecimal.valueOf(2), 1, RoundingMode.UNNECESSARY);
    }

    @Transactional
    public List<BalanceView> balancesFor(UUID orgId, UUID employeeId, int year, LocalDate asOf) {
        EmployeeRef emp = directory.find(orgId, employeeId).orElseThrow(() -> ApiException.notFound("Employee"));
        List<BalanceView> views = new ArrayList<>();
        for (LeaveType type : types.findByOrganizationIdAndActiveTrueOrderByCode(orgId)) {
            if (!type.eligibleFor(emp.gender())) continue;
            ensureAllocations(orgId, emp, type, year, asOf);
            LeaveBalance b = balances.findByEmployeeIdAndLeaveTypeIdAndYear(employeeId, type.getId(), year).orElse(null);
            Optional<LeavePolicy> policy = policies.forYear(type.getId(), calendars.leaveYear(orgId), year);
            views.add(new BalanceView(type.getId(), type.getCode(), type.getName(), type.getColor(), year,
                    b == null ? BigDecimal.ZERO : b.getEntitled(), b == null ? BigDecimal.ZERO : b.getConsumed(),
                    b == null ? BigDecimal.ZERO : b.getReserved(), b == null ? BigDecimal.ZERO : b.available(),
                    policy.map(LeavePolicy::getVersionNo).orElse(null), policy.map(p -> p.getAccrualMethod().name()).orElse(null),
                    policy.map(p -> p.getCarryForwardMax() != null && p.getCarryForwardMax().signum() == 0).orElse(false), type.isMedical(),
                    type.isPaid(), type.isGeneralPurpose()));
        }
        return views;
    }

    public record LedgerEntry(UUID id, String type, BigDecimal amount, LocalDate effectiveDate, UUID leaveRequestId,
                              String reason, UUID createdBy, java.time.Instant createdAt) {}

    @Transactional(readOnly = true)
    public List<LedgerEntry> ledger(UUID employeeId, UUID leaveTypeId, int year) {
        return balances.findByEmployeeIdAndLeaveTypeIdAndYear(employeeId, leaveTypeId, year)
                .map(b -> ledger.findByBalanceIdOrderByCreatedAtAsc(b.getId()).stream()
                        .map(t -> new LedgerEntry(t.getId(), t.getType().name(), t.getAmount(), t.getEffectiveDate(),
                                t.getLeaveRequestId(), t.getReason(), t.getCreatedBy(), t.getCreatedAt())).toList())
                .orElse(List.of());
    }

    /** Administrative adjustment (positive credit or negative debit of entitlement), always audited. */
    @Transactional
    public BalanceView adjust(CurrentUser actor, UUID employeeId, UUID leaveTypeId, int year, BigDecimal amount, String reason,
                              String idempotencyKey, boolean aiAssisted) {
        if (amount == null || amount.signum() == 0) throw ApiException.badRequest("INVALID_AMOUNT", "Adjustment amount must be non-zero");
        if (amount.abs().compareTo(new BigDecimal("365")) > 0) throw ApiException.badRequest("INVALID_AMOUNT", "Adjustment amount is out of range");
        if (amount.remainder(LeaveCalculator.HALF).signum() != 0) throw ApiException.badRequest("INVALID_AMOUNT", "Adjustments must be in half-day increments");
        if (reason == null || reason.isBlank()) throw ApiException.badRequest("REASON_REQUIRED", "A reason is required for balance adjustments");
        UUID org = actor.organizationId();
        EmployeeRef emp = directory.find(org, employeeId).orElseThrow(() -> ApiException.notFound("Employee"));
        if (employeeId.equals(actor.employeeId())) {
            throw ApiException.forbidden("You cannot adjust your own leave balance");
        }
        LeaveType type = types.findByIdAndOrganizationId(leaveTypeId, org).orElseThrow(() -> ApiException.notFound("Leave type"));
        lockEmployee(employeeId);
        ensureAllocations(org, emp, type, year, LocalDate.now(clock));
        LeaveBalance balance = lock(org, employeeId, leaveTypeId, year);
        LeavePolicy policy = policies.forYear(leaveTypeId, calendars.leaveYear(org), year).orElse(null);
        if (amount.signum() < 0 && balance.available().add(amount).signum() < 0 && (policy == null || !policy.isAllowNegative())) {
            throw ApiException.unprocessable("INSUFFICIENT_BALANCE", "This debit would make the available balance negative");
        }
        String key = "ADJ:" + (idempotencyKey != null ? idempotencyKey : UUID.randomUUID().toString());
        boolean posted = post(balance, TxType.ADJUSTMENT, amount, LocalDate.now(clock), null, reason.trim(), key, actor.userId());
        if (posted) {
            Map<String, Object> details = Map.of("employeeId", employeeId.toString(), "leaveType", type.getCode(), "year", year,
                    "amount", amount.toPlainString(), "reason", reason.trim());
            if (aiAssisted) audit.recordAiAssisted(actor, "leave.balance.adjusted", "leave_balance", balance.getId(), details);
            else audit.record(actor, "leave.balance.adjusted", "leave_balance", balance.getId(), details);
            events.publish("leave.balance.adjusted", 1, LeaveModule.ID, org, "leave_balance", balance.getId(),
                    Map.of("employeeId", employeeId.toString(), "leaveTypeCode", type.isMedical() ? "PROTECTED" : type.getCode(),
                            "year", year, "amount", amount.toPlainString()));
        }
        return balancesFor(org, employeeId, year, LocalDate.now(clock)).stream()
                .filter(v -> v.leaveTypeId().equals(leaveTypeId)).findFirst().orElseThrow();
    }

    public record Discrepancy(UUID balanceId, UUID employeeId, UUID leaveTypeId, int year, String bucket,
                              BigDecimal cached, BigDecimal ledger) {}

    /** Compares every cached balance with the sum of its ledger. Read-only: discrepancies are reported, not auto-fixed. */
    @Transactional(readOnly = true)
    public List<Discrepancy> reconcile(UUID orgId, int year) {
        List<Discrepancy> out = new ArrayList<>();
        for (LeaveBalance b : balances.findByOrganizationIdAndYear(orgId, year)) {
            BigDecimal ent = ledger.sumByTypes(b.getId(), List.of(TxType.OPENING, TxType.ALLOCATION, TxType.ACCRUAL,
                    TxType.CARRY_FORWARD, TxType.EXPIRY, TxType.ADJUSTMENT));
            BigDecimal res = ledger.sumByTypes(b.getId(), List.of(TxType.RESERVATION, TxType.RESERVATION_RELEASE));
            BigDecimal con = ledger.sumByTypes(b.getId(), CONSUMPTION_TYPES);
            if (ent.compareTo(b.getEntitled()) != 0) out.add(new Discrepancy(b.getId(), b.getEmployeeId(), b.getLeaveTypeId(), year, "ENTITLED", b.getEntitled(), ent));
            if (res.compareTo(b.getReserved()) != 0) out.add(new Discrepancy(b.getId(), b.getEmployeeId(), b.getLeaveTypeId(), year, "RESERVED", b.getReserved(), res));
            if (con.compareTo(b.getConsumed()) != 0) out.add(new Discrepancy(b.getId(), b.getEmployeeId(), b.getLeaveTypeId(), year, "CONSUMED", b.getConsumed(), con));
        }
        return out;
    }
}
