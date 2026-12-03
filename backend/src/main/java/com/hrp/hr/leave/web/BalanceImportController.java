package com.hrp.hr.leave.web;

import com.hrp.hr.leave.service.BalanceImportService;
import com.hrp.platform.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Opening-balance import from CSV text. */
@RestController
@RequestMapping("/api/v1/leave/balances/import")
public class BalanceImportController {

    private final BalanceImportService service;
    private final CurrentUserProvider users;

    public BalanceImportController(BalanceImportService service, CurrentUserProvider users) {
        this.service = service;
        this.users = users;
    }

    public record ImportRequest(@NotNull @Size(max = 2_000_000) String csv, boolean dryRun) {}

    @PostMapping
    public BalanceImportService.ImportResult importCsv(@Valid @RequestBody ImportRequest body) {
        return service.importCsv(users.get(), body.csv(), body.dryRun());
    }

    @GetMapping("/columns")
    public List<String> columns() {
        return BalanceImportService.COLUMNS;
    }
}
