package com.hrp.hr.leave.web;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.service.*;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.common.PageResponse;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import java.math.BigDecimal;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;

@RestController
@RequestMapping("/api/v1/leave")
public class LeaveRequestController {

    private final LeaveRequestService service;
    private final LeaveRequestRepository repository;
    private final LeaveDocumentService documents;
    private final LeaveReviewService review;
    private final LeaveAccess access;
    private final LeaveViews views;
    private final CurrentUserProvider users;
    private final EmployeeDirectory directory;
    private final CombinedLeaveService combined;

    public LeaveRequestController(LeaveRequestService service, LeaveRequestRepository repository, LeaveDocumentService documents,
                                  LeaveReviewService review, LeaveAccess access, LeaveViews views, CurrentUserProvider users,
                                  EmployeeDirectory directory, CombinedLeaveService combined) {
        this.directory = directory;
        this.combined = combined;
        this.service = service;
        this.repository = repository;
        this.documents = documents;
        this.review = review;
        this.access = access;
        this.views = views;
        this.users = users;
    }

    public record RequestBody(@NotNull UUID leaveTypeId, @NotNull LocalDate startDate, @NotNull LocalDate endDate,
                              DayPortion startPortion, DayPortion endPortion, @Size(max = 1000) String reason,
                              @DecimalMin("0.5") @DecimalMax("23.5") BigDecimal hours) {
        LeaveRequestService.RequestInput toInput() {
            return new LeaveRequestService.RequestInput(leaveTypeId, startDate, endDate, startPortion, endPortion, reason, hours);
        }
    }

    public record DraftUpdate(@NotNull UUID leaveTypeId, @NotNull LocalDate startDate, @NotNull LocalDate endDate,
                              DayPortion startPortion, DayPortion endPortion, @Size(max = 1000) String reason, long version,
                              @DecimalMin("0.5") @DecimalMax("23.5") BigDecimal hours) {}

    public record VersionedAction(long version, @Size(max = 1000) String comment) {}

    public record RequestDetail(LeaveViews.RequestView request, List<LeaveViews.DecisionView> history,
                                List<DocumentMeta> documents) {}

    @PostMapping("/requests/preview")
    @Transactional
    public LeaveViews.EvaluationView preview(@Valid @org.springframework.web.bind.annotation.RequestBody RequestBody body,
                                             @RequestParam(required = false) UUID existingRequestId) {
        return views.evaluation(service.preview(users.get(), body.toInput(), existingRequestId));
    }

    @PostMapping("/requests")
    @ResponseStatus(HttpStatus.CREATED)
    public LeaveViews.RequestView submit(@Valid @org.springframework.web.bind.annotation.RequestBody RequestBody body,
                                         @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                         @RequestParam(defaultValue = "false") boolean draft) {
        CurrentUser user = users.get();
        LeaveRequest r = draft ? service.saveDraft(user, body.toInput()) : service.submit(user, body.toInput(), idempotencyKey);
        return views.request(user, r);
    }

    public record CombinedPart(@NotNull UUID leaveTypeId, @Min(1) @Max(366) int days) {}

    /** @param parts the split in date order; omit it in a preview to get a suggested split */
    public record CombinedBody(@NotNull LocalDate startDate, @NotNull LocalDate endDate,
                               @Size(max = CombinedLeaveService.MAX_PARTS) List<@Valid CombinedPart> parts, @Size(max = 1000) String reason) {
        List<CombinedLeaveService.Part> toParts() {
            return parts == null ? List.of() : parts.stream().map(p -> new CombinedLeaveService.Part(p.leaveTypeId(), p.days())).toList();
        }
    }

    @PostMapping("/requests/combined/preview")
    public CombinedLeaveService.Plan previewCombined(@Valid @org.springframework.web.bind.annotation.RequestBody CombinedBody body) {
        return combined.preview(users.get(), body.startDate(), body.endDate(), body.toParts());
    }

    @PostMapping("/requests/combined")
    @ResponseStatus(HttpStatus.CREATED)
    public List<LeaveViews.RequestView> submitCombined(@Valid @org.springframework.web.bind.annotation.RequestBody CombinedBody body,
                                                       @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        CurrentUser user = users.get();
        return views.requests(user, combined.submit(user, body.startDate(), body.endDate(), body.toParts(), body.reason(), idempotencyKey));
    }

    @PutMapping("/requests/{id}")
    public LeaveViews.RequestView updateDraft(@PathVariable UUID id, @Valid @org.springframework.web.bind.annotation.RequestBody DraftUpdate body) {
        CurrentUser user = users.get();
        LeaveRequest r = service.updateDraft(user, id, new LeaveRequestService.RequestInput(body.leaveTypeId(), body.startDate(),
                body.endDate(), body.startPortion(), body.endPortion(), body.reason(), body.hours()), body.version());
        return views.request(user, r);
    }

    @PostMapping("/requests/{id}/submit")
    public LeaveViews.RequestView submitDraft(@PathVariable UUID id, @Valid @org.springframework.web.bind.annotation.RequestBody VersionedAction body) {
        CurrentUser user = users.get();
        return views.request(user, service.submitDraft(user, id, body.version()));
    }

    @PostMapping("/requests/{id}/cancel")
    public LeaveViews.RequestView cancel(@PathVariable UUID id, @Valid @org.springframework.web.bind.annotation.RequestBody VersionedAction body) {
        CurrentUser user = users.get();
        return views.request(user, service.cancel(user, id, body.version(), body.comment()));
    }

    @PostMapping("/requests/{id}/approve")
    public LeaveViews.RequestView approve(@PathVariable UUID id, @Valid @org.springframework.web.bind.annotation.RequestBody VersionedAction body) {
        CurrentUser user = users.get();
        return views.request(user, service.approve(user, id, body.version(), body.comment()));
    }

    @PostMapping("/requests/{id}/reject")
    public LeaveViews.RequestView reject(@PathVariable UUID id, @Valid @org.springframework.web.bind.annotation.RequestBody VersionedAction body) {
        CurrentUser user = users.get();
        return views.request(user, service.reject(user, id, body.version(), body.comment()));
    }

    @GetMapping("/requests/{id}")
    @Transactional(readOnly = true)
    public RequestDetail get(@PathVariable UUID id) {
        CurrentUser user = users.get();
        LeaveRequest r = service.get(user, id);
        return new RequestDetail(views.request(user, r), views.decisions(service.history(user, id)), documents.list(user, id));
    }

    /** Deterministic review summary for approvers (policy checks, balances, staffing impact). Works without AI. */
    @GetMapping("/requests/{id}/review")
    @Transactional
    public LeaveReviewService.Review reviewSummary(@PathVariable UUID id) {
        return review.review(users.get(), id);
    }

    @GetMapping("/requests/mine")
    @Transactional(readOnly = true)
    public PageResponse<LeaveViews.RequestView> mine(@RequestParam(required = false) LeaveStatus status,
                                                     @RequestParam(defaultValue = "0") int page,
                                                     @RequestParam(required = false) Integer size) {
        CurrentUser user = users.get();
        if (user.employeeId() == null) throw ApiException.forbidden("No employee profile is linked to your account");
        Collection<LeaveStatus> statuses = status == null ? EnumSet.allOf(LeaveStatus.class) : List.of(status);
        Page<LeaveRequest> p = repository.findByEmployeeIdAndOrganizationIdAndStatusInOrderByCreatedAtDesc(user.employeeId(),
                user.organizationId(), statuses, PageRequest.of(Math.max(0, page), PageResponse.clampSize(size)));
        List<LeaveViews.RequestView> items = views.requests(user, p.getContent());
        return new PageResponse<>(items, p.getNumber(), p.getSize(), p.getTotalElements(), p.getTotalPages());
    }

    /** Search within the caller's authorized scope (team or organization). Drafts of others are never returned. */
    @GetMapping("/requests")
    @Transactional(readOnly = true)
    public PageResponse<LeaveViews.RequestView> search(@RequestParam(defaultValue = "TEAM") LeaveAccess.Scope scope,
                                                       @RequestParam(required = false) LeaveStatus status,
                                                       @RequestParam(required = false) UUID leaveTypeId,
                                                       @RequestParam(required = false) UUID employeeId,
                                                       @RequestParam(required = false) UUID departmentId,
                                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                       @RequestParam(defaultValue = "0") int page,
                                                       @RequestParam(required = false) Integer size) {
        CurrentUser user = users.get();
        Optional<Set<UUID>> scoped = access.employeesForScope(user, scope);
        Set<UUID> ids = scoped.map(HashSet::new).orElse(null);
        if (departmentId != null) {
            Set<UUID> inDept = new HashSet<>();
            directory.all(user.organizationId(), false).stream().filter(e -> departmentId.equals(e.departmentId())).forEach(e -> inDept.add(e.id()));
            if (ids == null) ids = inDept;
            else ids.retainAll(inDept);
        }
        Collection<LeaveStatus> statuses = status == null || status == LeaveStatus.DRAFT
                ? List.of(LeaveStatus.PENDING, LeaveStatus.APPROVED, LeaveStatus.REJECTED, LeaveStatus.CANCELLED) : List.of(status);
        LocalDate f = from != null ? from : LocalDate.of(2000, 1, 1);
        LocalDate t = to != null ? to : LocalDate.of(2100, 12, 31);
        boolean restrict = ids != null;
        Collection<UUID> empIds = restrict ? (ids.isEmpty() ? List.of(new UUID(0, 0)) : ids) : List.of(new UUID(0, 0));
        Page<LeaveRequest> p = repository.search(user.organizationId(), restrict, empIds, statuses, leaveTypeId, employeeId, f, t,
                PageRequest.of(Math.max(0, page), PageResponse.clampSize(size)));
        List<LeaveViews.RequestView> items = views.requests(user, p.getContent());
        return new PageResponse<>(items, p.getNumber(), p.getSize(), p.getTotalElements(), p.getTotalPages());
    }

    @GetMapping("/approvals/pending")
    @Transactional(readOnly = true)
    public List<LeaveViews.RequestView> pending() {
        CurrentUser user = users.get();
        return views.requests(user, service.pendingForApprover(user));
    }

    @PostMapping(value = "/requests/{id}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public DocumentMeta upload(@PathVariable UUID id, @RequestParam("file") MultipartFile file) throws IOException {
        return documents.upload(users.get(), id, file.getOriginalFilename(), file.getContentType(), file.getBytes());
    }

    @GetMapping("/requests/{id}/documents/{documentId}")
    public ResponseEntity<byte[]> download(@PathVariable UUID id, @PathVariable UUID documentId) {
        LeaveDocument doc = documents.download(users.get(), id, documentId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(doc.getFileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(doc.getContentType()))
                .body(doc.getContent());
    }
}
