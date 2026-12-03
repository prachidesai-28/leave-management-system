package com.hrp.hr.employees.web;

import com.hrp.hr.employees.service.EmployeeImportService;
import com.hrp.platform.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Bulk employee import from CSV text (the browser reads the file and sends its text). */
@RestController
@RequestMapping("/api/v1/employees/import")
public class EmployeeImportController {

    private final EmployeeImportService service;
    private final CurrentUserProvider users;

    public EmployeeImportController(EmployeeImportService service, CurrentUserProvider users) {
        this.service = service;
        this.users = users;
    }

    public record ImportRequest(@NotNull @Size(max = 2_000_000) String csv, boolean dryRun) {}

    @PostMapping
    public EmployeeImportService.ImportResult importCsv(@Valid @RequestBody ImportRequest body) {
        return service.importCsv(users.get(), body.csv(), body.dryRun());
    }

    @GetMapping("/columns")
    public List<String> columns() {
        return EmployeeImportService.COLUMNS;
    }
}
