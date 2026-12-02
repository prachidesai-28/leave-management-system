package com.hrp.hr.leave.web;

import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.hr.leave.service.BalanceLedgerService;
import com.hrp.hr.leave.service.LeaveAccess;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/leave/balances")
public class LeaveBalanceController {

    private final BalanceLedgerService ledger;
    private final LeaveAccess access;
    private final CalendarService calendars;
    private final CurrentUserProvider users;

    public LeaveBalanceController(BalanceLedgerService ledger, LeaveAccess access, CalendarService calendars, CurrentUserProvider users) {
        this.ledger = ledger;
        this.access = access;
        this.calendars = calendars;
        this.users = users;
    }

    public record AdjustmentRequest(@NotNull UUID employeeId, @NotNull UUID leaveTypeId, @NotNull Integer year,
                                    @NotNull BigDecimal amount, @NotBlank @Size(max = 500) String reason) {}

    @GetMapping("/me")
    public List<BalanceLedgerService.BalanceView> mine(@RequestParam(required = false) Integer year) {
        CurrentUser user = users.require(Permissions.LEAVE_SELF);
        if (user.employeeId() == null) throw ApiException.forbidden("No employee profile is linked to your account");
        return balances(user, user.employeeId(), year);
    }

    @GetMapping("/{employeeId}")
    public List<BalanceLedgerService.BalanceView> forEmployee(@PathVariable UUID employeeId, @RequestParam(required = false) Integer year) {
        CurrentUser user = users.get();
        access.requireViewEmployee(user, employeeId);
        return balances(user, employeeId, year);
    }

    @GetMapping("/{employeeId}/ledger")
    public List<BalanceLedgerService.LedgerEntry> ledger(@PathVariable UUID employeeId, @RequestParam UUID leaveTypeId,
                                                        @RequestParam(required = false) Integer year) {
        CurrentUser user = users.get();
        access.requireViewEmployee(user, employeeId);
        int y = year != null ? year : calendars.today(user.organizationId()).getYear();
        balances(user, employeeId, y);
        return ledger.ledger(employeeId, leaveTypeId, y);
    }

    @PostMapping("/adjustments")
    public BalanceLedgerService.BalanceView adjust(@Valid @RequestBody AdjustmentRequest body,
                                                   @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        CurrentUser user = users.require(Permissions.LEAVE_BALANCE_ADJUST);
        return ledger.adjust(user, body.employeeId(), body.leaveTypeId(), body.year(), body.amount(), body.reason(), key, false);
    }

    @GetMapping("/reconciliation")
    public List<BalanceLedgerService.Discrepancy> reconcile(@RequestParam(required = false) Integer year) {
        CurrentUser user = users.require(Permissions.LEAVE_BALANCE_ADJUST);
        return ledger.reconcile(user.organizationId(), year != null ? year : calendars.today(user.organizationId()).getYear());
    }

    private List<BalanceLedgerService.BalanceView> balances(CurrentUser user, UUID employeeId, Integer year) {
        LocalDate today = calendars.today(user.organizationId());
        int y = year != null ? year : today.getYear();
        if (y < 2000 || y > today.getYear() + 1) throw ApiException.badRequest("INVALID_YEAR", "Year is out of range");
        LocalDate asOf = y == today.getYear() ? today : (y < today.getYear() ? LocalDate.of(y, 12, 31) : LocalDate.of(y, 1, 1));
        return ledger.balancesFor(user.organizationId(), employeeId, y, asOf);
    }
}
