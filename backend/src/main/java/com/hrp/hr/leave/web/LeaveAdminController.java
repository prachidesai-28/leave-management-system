package com.hrp.hr.leave.web;

import com.hrp.hr.leave.domain.LeaveException;
import com.hrp.hr.leave.domain.PolicyDocument;
import com.hrp.hr.leave.service.LeaveExceptionService;
import com.hrp.hr.leave.service.LeaveJobs;
import com.hrp.hr.leave.service.PolicyDocumentService;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/** Exception queue, policy documents and administrative job triggers. */
@RestController
@RequestMapping("/api/v1/leave")
public class LeaveAdminController {

    private final LeaveExceptionService exceptions;
    private final PolicyDocumentService policyDocuments;
    private final LeaveJobs jobs;
    private final CurrentUserProvider users;

    public LeaveAdminController(LeaveExceptionService exceptions, PolicyDocumentService policyDocuments, LeaveJobs jobs, CurrentUserProvider users) {
        this.exceptions = exceptions;
        this.policyDocuments = policyDocuments;
        this.jobs = jobs;
        this.users = users;
    }

    public record ExceptionView(UUID id, String type, String severity, String status, String subjectType, String subjectId,
                                UUID employeeId, String title, String reason, Map<String, Object> evidence, Instant detectedAt,
                                Instant lastSeenAt, Instant resolvedAt, String resolutionNote, long version) {
        static ExceptionView of(LeaveException e) {
            return new ExceptionView(e.getId(), e.getType(), e.getSeverity().name(), e.getStatus().name(), e.getSubjectType(),
                    e.getSubjectId(), e.getEmployeeId(), e.getTitle(), e.getReason(), e.getEvidence(), e.getDetectedAt(),
                    e.getLastSeenAt(), e.getResolvedAt(), e.getResolutionNote(), e.getVersion());
        }
    }

    public record ExceptionAction(@NotNull LeaveException.Status status, @Size(max = 1000) String note, long version) {}

    public record PolicyDocRequest(@NotBlank @Size(max = 200) String title, @NotBlank @Size(max = 40) String versionLabel,
                                   @NotNull LocalDate effectiveFrom, @NotBlank String markdown) {}

    public record SectionView(int ordinal, String anchor, String heading, String body) {}

    public record PolicyDocView(UUID id, String title, String versionLabel, LocalDate effectiveFrom, String status,
                                Instant publishedAt, List<SectionView> sections) {
        static PolicyDocView of(PolicyDocument d) {
            return new PolicyDocView(d.getId(), d.getTitle(), d.getVersionLabel(), d.getEffectiveFrom(), d.getStatus().name(),
                    d.getPublishedAt(), d.getSections().stream().map(s -> new SectionView(s.getOrdinal(), s.getAnchor(), s.getHeading(), s.getBody())).toList());
        }
    }

    // ------------------------------------------------------------ exceptions

    @GetMapping("/exceptions")
    public List<ExceptionView> list(@RequestParam(defaultValue = "OPEN,ACKNOWLEDGED") List<LeaveException.Status> status,
                                    @RequestParam(required = false) String type) {
        return exceptions.list(users.get(), status, type).stream().map(ExceptionView::of).toList();
    }

    @PostMapping("/exceptions/detect")
    public LeaveExceptionService.DetectionResult detect() {
        CurrentUser user = users.require(Permissions.LEAVE_EXCEPTION_MANAGE);
        return exceptions.detect(user.organizationId());
    }

    @PostMapping("/exceptions/{id}/status")
    public ExceptionView updateStatus(@PathVariable UUID id, @Valid @RequestBody ExceptionAction body) {
        return ExceptionView.of(exceptions.updateStatus(users.get(), id, body.status(), body.note(), body.version()));
    }

    // ------------------------------------------------------------ policy documents

    @GetMapping("/policy-documents")
    public List<PolicyDocView> documents() {
        return policyDocuments.list(users.get()).stream().map(PolicyDocView::of).toList();
    }

    @GetMapping("/policy-documents/{id}")
    public PolicyDocView document(@PathVariable UUID id) {
        return PolicyDocView.of(policyDocuments.get(users.get(), id));
    }

    @PostMapping("/policy-documents")
    @ResponseStatus(HttpStatus.CREATED)
    public PolicyDocView create(@Valid @RequestBody PolicyDocRequest body) {
        return PolicyDocView.of(policyDocuments.create(users.require(Permissions.LEAVE_CONFIG_MANAGE), body.title(), body.versionLabel(),
                body.effectiveFrom(), body.markdown()));
    }

    @PutMapping("/policy-documents/{id}")
    public PolicyDocView update(@PathVariable UUID id, @Valid @RequestBody PolicyDocRequest body) {
        return PolicyDocView.of(policyDocuments.update(users.require(Permissions.LEAVE_CONFIG_MANAGE), id, body.title(), body.versionLabel(),
                body.effectiveFrom(), body.markdown()));
    }

    @PostMapping("/policy-documents/{id}/publish")
    public PolicyDocView publish(@PathVariable UUID id) {
        return PolicyDocView.of(policyDocuments.publish(users.require(Permissions.LEAVE_CONFIG_MANAGE), id));
    }

    // ------------------------------------------------------------ jobs

    @PostMapping("/jobs/accruals")
    public Map<String, Object> runAccruals() {
        CurrentUser user = users.require(Permissions.LEAVE_CONFIG_MANAGE);
        return Map.of("employeesProcessed", jobs.runAccruals(user.organizationId()));
    }
}
