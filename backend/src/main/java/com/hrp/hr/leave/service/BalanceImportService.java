package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.leave.domain.LeaveType;
import com.hrp.hr.leave.domain.LeaveTypeRepository;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.common.Csv;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * Opening-balance import from CSV, for moving to this system mid-year: each row credits (or, if negative, debits)
 * one employee's leave type for a leave year. All or nothing, with a dry run. Each row is keyed by the file's
 * content, so uploading the same file again changes nothing.
 */
@Service
public class BalanceImportService {

    public static final int MAX_ROWS = 5000;
    public static final List<String> COLUMNS = List.of("employee_code", "leave_type_code", "days", "year", "reason");

    private final BalanceLedgerService ledger;
    private final EmployeeDirectory directory;
    private final LeaveTypeRepository types;
    private final CalendarService calendars;
    private final AuditService audit;
    private final TransactionTemplate tx;

    public BalanceImportService(BalanceLedgerService ledger, EmployeeDirectory directory, LeaveTypeRepository types,
                                CalendarService calendars, AuditService audit, PlatformTransactionManager txManager) {
        this.ledger = ledger;
        this.directory = directory;
        this.types = types;
        this.calendars = calendars;
        this.audit = audit;
        this.tx = new TransactionTemplate(txManager);
    }

    public record RowError(int line, String column, String message) {}

    public record ImportResult(boolean dryRun, boolean saved, int rows, int posted, int alreadyImported, List<RowError> errors) {}

    public ImportResult importCsv(CurrentUser actor, String csv, boolean dryRun) {
        CurrentUserProvider.require(actor, Permissions.LEAVE_BALANCE_ADJUST);
        Csv.Table table = Csv.parse(csv, MAX_ROWS);
        Csv.requireColumns(table, "employee_code", "leave_type_code", "days");
        String fileKey = sha256(csv.replace("\r\n", "\n").trim()).substring(0, 24);
        List<RowError> errors = new ArrayList<>();
        int[] posted = {0};
        int[] skipped = {0};
        tx.executeWithoutResult(status -> {
            UUID org = actor.organizationId();
            Map<String, UUID> byCode = new HashMap<>();
            directory.all(org, false).forEach(e -> byCode.put(e.employeeCode().toLowerCase(Locale.ROOT), e.id()));
            Map<String, LeaveType> typeByCode = new HashMap<>();
            types.findByOrganizationIdOrderByCode(org).forEach(t -> typeByCode.put(t.getCode().toLowerCase(Locale.ROOT), t));
            int currentYear = calendars.currentLeaveYear(org);
            for (Csv.Row row : table.rows()) {
                int before = errors.size();
                String code = row.get("employee_code");
                UUID emp = code == null ? null : byCode.get(code.toLowerCase(Locale.ROOT));
                if (emp == null) errors.add(new RowError(row.line(), "employee_code", code == null ? "Employee code is required" : "No employee with code " + code));
                String typeCode = row.get("leave_type_code");
                LeaveType type = typeCode == null ? null : typeByCode.get(typeCode.toLowerCase(Locale.ROOT));
                if (type == null) errors.add(new RowError(row.line(), "leave_type_code", typeCode == null ? "Leave type code is required" : "No leave type with code " + typeCode));
                BigDecimal days = null;
                try {
                    days = row.get("days") == null ? null : new BigDecimal(row.get("days"));
                } catch (NumberFormatException e) {
                    // reported below
                }
                if (days == null) errors.add(new RowError(row.line(), "days", "Days must be a number, such as 4 or 2.5"));
                int year = currentYear;
                if (row.get("year") != null) {
                    try {
                        year = Integer.parseInt(row.get("year"));
                        if (year < currentYear - 1 || year > currentYear + 1) {
                            errors.add(new RowError(row.line(), "year", "Year must be the current leave year (" + currentYear + ") or the one before or after"));
                        }
                    } catch (NumberFormatException e) {
                        errors.add(new RowError(row.line(), "year", "Year must be a number such as " + currentYear));
                    }
                }
                if (errors.size() > before) continue;
                String key = "IMPORT:" + fileKey + ":" + row.line();
                if (ledger.hasPosting("ADJ:" + key)) { skipped[0]++; continue; }
                String reason = row.get("reason") == null ? "Opening balance (import)" : row.get("reason");
                if (reason.length() > 500) reason = reason.substring(0, 500);
                try {
                    ledger.adjust(actor, emp, type.getId(), year, days, reason, key, false);
                    posted[0]++;
                } catch (ApiException ex) {
                    errors.add(new RowError(row.line(), null, ex.getMessage()));
                }
            }
            if (dryRun || !errors.isEmpty()) status.setRollbackOnly();
            else if (posted[0] > 0) {
                audit.record(actor, "leave.balance.imported", "organization", actor.organizationId(), Map.of("rows", posted[0], "file", fileKey));
            }
        });
        boolean saved = !dryRun && errors.isEmpty();
        return new ImportResult(dryRun, saved, table.rows().size(), saved ? posted[0] : 0, skipped[0], errors);
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
