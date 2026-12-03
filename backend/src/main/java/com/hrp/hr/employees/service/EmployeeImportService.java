package com.hrp.hr.employees.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.common.Csv;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Bulk employee import from CSV. All or nothing: if any row has a problem nothing is saved and every problem is
 * reported with its line number. A dry run checks the file the same way and always saves nothing.
 * A manager can be an existing employee or one earlier in the same file.
 */
@Service
public class EmployeeImportService {

    public static final int MAX_ROWS = 2000;
    public static final List<String> COLUMNS = List.of("employee_code", "first_name", "last_name", "email", "join_date",
            "job_title", "department_code", "manager_code", "gender", "location", "initial_password");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final EmployeeService employees;
    private final EmployeeDirectory directory;
    private final AuditService audit;
    private final TransactionTemplate tx;

    public EmployeeImportService(EmployeeService employees, EmployeeDirectory directory, AuditService audit, PlatformTransactionManager txManager) {
        this.employees = employees;
        this.directory = directory;
        this.audit = audit;
        this.tx = new TransactionTemplate(txManager);
    }

    public record RowError(int line, String column, String message) {}

    public record ImportResult(boolean dryRun, boolean saved, int rows, int created, List<RowError> errors) {}

    public ImportResult importCsv(CurrentUser actor, String csv, boolean dryRun) {
        CurrentUserProvider.require(actor, Permissions.EMPLOYEE_MANAGE);
        Csv.Table table = Csv.parse(csv, MAX_ROWS);
        Csv.requireColumns(table, "employee_code", "first_name", "last_name", "email", "join_date");
        List<RowError> errors = new ArrayList<>();
        int[] created = {0};
        tx.executeWithoutResult(status -> {
            UUID org = actor.organizationId();
            Map<String, UUID> departments = new HashMap<>();
            directory.departments(org).forEach(d -> departments.put(d.code().toLowerCase(Locale.ROOT), d.id()));
            Map<String, UUID> byCode = new HashMap<>();
            directory.all(org, false).forEach(e -> byCode.put(e.employeeCode().toLowerCase(Locale.ROOT), e.id()));
            Set<String> fileCodes = new HashSet<>();
            Set<String> fileEmails = new HashSet<>();
            for (Csv.Row row : table.rows()) {
                int before = errors.size();
                String code = row.get("employee_code");
                String first = row.get("first_name");
                String last = row.get("last_name");
                String email = row.get("email");
                if (code == null) errors.add(new RowError(row.line(), "employee_code", "Employee code is required"));
                else if (code.length() > 30) errors.add(new RowError(row.line(), "employee_code", "Employee code is at most 30 characters"));
                else if (!fileCodes.add(code.toLowerCase(Locale.ROOT))) errors.add(new RowError(row.line(), "employee_code", code + " appears more than once in the file"));
                if (first == null) errors.add(new RowError(row.line(), "first_name", "First name is required"));
                if (last == null) errors.add(new RowError(row.line(), "last_name", "Last name is required"));
                if (email == null || !EMAIL.matcher(email).matches()) errors.add(new RowError(row.line(), "email", "A valid email is required"));
                else if (!fileEmails.add(email.toLowerCase(Locale.ROOT))) errors.add(new RowError(row.line(), "email", email + " appears more than once in the file"));
                LocalDate join = date(row, "join_date", true, errors);
                UUID dept = null;
                String deptCode = row.get("department_code");
                if (deptCode != null) {
                    dept = departments.get(deptCode.toLowerCase(Locale.ROOT));
                    if (dept == null) errors.add(new RowError(row.line(), "department_code", "No department with code " + deptCode));
                }
                UUID manager = null;
                String mgrCode = row.get("manager_code");
                if (mgrCode != null) {
                    manager = byCode.get(mgrCode.toLowerCase(Locale.ROOT));
                    if (manager == null) errors.add(new RowError(row.line(), "manager_code",
                            "No employee with code " + mgrCode + " (a manager must exist already or come earlier in the file)"));
                }
                if (errors.size() > before) continue;
                try {
                    EmployeeRef e = employees.create(actor, new EmployeeService.EmployeeInput(code, first, last, email, row.get("job_title"),
                            dept, manager, join, null, row.get("initial_password"), row.get("gender"), row.get("location")));
                    byCode.put(code.toLowerCase(Locale.ROOT), e.id());
                    created[0]++;
                } catch (ApiException ex) {
                    errors.add(new RowError(row.line(), null, ex.getMessage()));
                }
            }
            if (dryRun || !errors.isEmpty()) status.setRollbackOnly();
            else audit.record(actor, "employee.imported", "organization", actor.organizationId(), Map.of("created", created[0]));
        });
        boolean saved = !dryRun && errors.isEmpty();
        return new ImportResult(dryRun, saved, table.rows().size(), saved ? created[0] : 0, errors);
    }

    static LocalDate date(Csv.Row row, String column, boolean required, List<RowError> errors) {
        String v = row.get(column);
        if (v == null) {
            if (required) errors.add(new RowError(row.line(), column, "Date is required (YYYY-MM-DD)"));
            return null;
        }
        try {
            return LocalDate.parse(v);
        } catch (DateTimeParseException e) {
            errors.add(new RowError(row.line(), column, "'" + v + "' is not a date in YYYY-MM-DD form"));
            return null;
        }
    }
}
