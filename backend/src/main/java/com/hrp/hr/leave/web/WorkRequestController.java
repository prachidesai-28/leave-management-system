package com.hrp.hr.leave.web;

import com.hrp.hr.leave.domain.WorkRequest;
import com.hrp.hr.leave.service.WorkRequestService;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Work from home and on-duty requests. */
@RestController
@RequestMapping("/api/v1/leave/work")
public class WorkRequestController {

    private final WorkRequestService service;
    private final CurrentUserProvider users;

    public WorkRequestController(WorkRequestService service, CurrentUserProvider users) {
        this.service = service;
        this.users = users;
    }

    public record Body(@NotNull WorkRequest.Kind kind, @NotNull LocalDate startDate, @NotNull LocalDate endDate,
                       @Size(max = 120) String place, @NotNull @Size(min = 1, max = 500) String reason) {}

    public record Decision(long version, @Size(max = 500) String comment) {}

    public record PolicyRequest(Integer wfhDaysPerMonth) {}

    @GetMapping("/mine")
    public List<WorkRequestService.WorkView> mine() {
        return service.mine(users.get());
    }

    @GetMapping("/pending")
    public List<WorkRequestService.WorkView> pending() {
        return service.pendingForApprover(users.get());
    }

    @GetMapping("/team")
    public List<WorkRequestService.WorkView> team(@RequestParam LocalDate from, @RequestParam LocalDate to) {
        return service.team(users.get(), from, to);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public WorkRequestService.WorkView create(@Valid @RequestBody Body body) {
        CurrentUser user = users.get();
        return service.view(user, service.request(user, body.kind(), body.startDate(), body.endDate(), body.place(), body.reason()));
    }

    @PostMapping("/{id}/approve")
    public WorkRequestService.WorkView approve(@PathVariable UUID id, @Valid @RequestBody Decision body) {
        CurrentUser user = users.get();
        return service.view(user, service.decide(user, id, true, body.comment(), body.version()));
    }

    @PostMapping("/{id}/reject")
    public WorkRequestService.WorkView reject(@PathVariable UUID id, @Valid @RequestBody Decision body) {
        CurrentUser user = users.get();
        return service.view(user, service.decide(user, id, false, body.comment(), body.version()));
    }

    @PostMapping("/{id}/cancel")
    public WorkRequestService.WorkView cancel(@PathVariable UUID id, @Valid @RequestBody Decision body) {
        CurrentUser user = users.get();
        return service.view(user, service.cancel(user, id, body.version()));
    }

    @GetMapping("/policy")
    public WorkRequestService.Policy policy() {
        return service.policy(users.get());
    }

    @PutMapping("/policy")
    public WorkRequestService.Policy updatePolicy(@RequestBody PolicyRequest body) {
        return service.updatePolicy(users.get(), body.wfhDaysPerMonth());
    }
}
