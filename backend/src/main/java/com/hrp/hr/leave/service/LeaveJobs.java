package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.LeaveModule;
import com.hrp.hr.leave.domain.LeaveType;
import com.hrp.hr.leave.domain.LeaveTypeRepository;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.platform.modules.ModuleStateService;
import com.hrp.platform.org.Organization;
import com.hrp.platform.org.OrganizationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;

/** Scheduled, idempotent background work for the leave module. Safe to run on several instances. */
@Component
public class LeaveJobs {

    private static final Logger log = LoggerFactory.getLogger(LeaveJobs.class);

    private final OrganizationRepository organizations;
    private final EmployeeDirectory directory;
    private final LeaveTypeRepository types;
    private final BalanceLedgerService ledger;
    private final LeaveExceptionService exceptions;
    private final CalendarService calendars;
    private final CompOffService compOff;
    private final ModuleStateService modules;
    private final TransactionTemplate tx;
    private final boolean enabled;

    public LeaveJobs(OrganizationRepository organizations, EmployeeDirectory directory, LeaveTypeRepository types,
                     BalanceLedgerService ledger, LeaveExceptionService exceptions, CalendarService calendars,
                     ModuleStateService modules, PlatformTransactionManager txManager, CompOffService compOff, @Value("${hrp.jobs.enabled:true}") boolean enabled) {
        this.organizations = organizations;
        this.directory = directory;
        this.types = types;
        this.ledger = ledger;
        this.exceptions = exceptions;
        this.calendars = calendars;
        this.compOff = compOff;
        this.modules = modules;
        this.tx = new TransactionTemplate(txManager);
        this.enabled = enabled;
    }

    /** Credits accruals, carry-forward and expiry for all active employees (each employee in its own transaction). */
    @Scheduled(cron = "0 15 1 * * *")
    public void accrueAll() {
        if (!enabled || !modules.isActive(LeaveModule.ID)) return;
        for (Organization org : organizations.findAll()) {
            runAccruals(org.getId());
            try {
                compOff.expire(org.getId());
            } catch (RuntimeException ex) {
                log.error("Comp-off expiry failed for org {}: {}", org.getId(), ex.getMessage());
            }
        }
    }

    public int runAccruals(java.util.UUID orgId) {
        LocalDate today = calendars.today(orgId);
        int processed = 0;
        for (EmployeeRef e : directory.all(orgId, true)) {
            try {
                tx.executeWithoutResult(s -> {
                    ledger.lockEmployee(e.id());
                    for (LeaveType t : types.findByOrganizationIdAndActiveTrueOrderByCode(orgId)) {
                        ledger.ensureAllocations(orgId, e, t, calendars.leaveYear(orgId).of(today), today);
                    }
                });
                processed++;
            } catch (RuntimeException ex) {
                log.error("Accrual failed for employee {}: {}", e.id(), ex.getMessage());
            }
        }
        return processed;
    }

    @Scheduled(cron = "0 */15 * * * *")
    public void detectExceptions() {
        if (!enabled || !modules.isActive(LeaveModule.ID)) return;
        for (Organization org : organizations.findAll()) {
            try {
                exceptions.detect(org.getId());
            } catch (RuntimeException ex) {
                log.error("Exception detection failed for org {}: {}", org.getId(), ex.getMessage());
            }
        }
    }
}
