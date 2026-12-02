package com.hrp.platform.reporting;

import com.hrp.platform.audit.AuditService;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/reports")
public class ReportController {

    private final ReportRegistry registry;
    private final CurrentUserProvider users;
    private final AuditService audit;

    public ReportController(ReportRegistry registry, CurrentUserProvider users, AuditService audit) {
        this.registry = registry;
        this.users = users;
        this.audit = audit;
    }

    public record ReportInfo(String id, String moduleId, String title, String description, List<String> parameters, boolean exportable) {}

    @GetMapping
    public List<ReportInfo> list() {
        CurrentUser user = users.get();
        boolean export = user.has(Permissions.LEAVE_REPORT_EXPORT);
        return registry.available(user).stream()
                .map(p -> new ReportInfo(p.id(), p.moduleId(), p.title(), p.description(), p.parameters(), export)).toList();
    }

    @GetMapping("/{id}")
    public ReportResult run(@PathVariable String id,
                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                            @RequestParam(required = false) UUID departmentId,
                            @RequestParam(required = false) UUID leaveTypeId,
                            @RequestParam(required = false) String status,
                            @RequestParam(required = false) Integer year,
                            @RequestParam(required = false) String scope) {
        return registry.run(users.get(), id, new ReportParams(from, to, departmentId, leaveTypeId, status, year, scope));
    }

    @GetMapping(value = "/{id}/export.csv")
    @Transactional
    public ResponseEntity<byte[]> export(@PathVariable String id,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                         @RequestParam(required = false) UUID departmentId,
                                         @RequestParam(required = false) UUID leaveTypeId,
                                         @RequestParam(required = false) String status,
                                         @RequestParam(required = false) Integer year,
                                         @RequestParam(required = false) String scope) {
        CurrentUser user = users.require(Permissions.LEAVE_REPORT_EXPORT);
        ReportResult result = registry.run(user, id, new ReportParams(from, to, departmentId, leaveTypeId, status, year, scope));
        audit.record(user, "report.exported", "report", id, Map.of("rows", result.rows().size()));
        byte[] csv = CsvWriter.write(result).getBytes(StandardCharsets.UTF_8);
        String filename = id.replaceAll("[^a-z0-9.-]", "-") + "-" + LocalDate.now() + ".csv";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(csv);
    }
}
