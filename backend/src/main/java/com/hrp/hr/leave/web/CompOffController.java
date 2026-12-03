package com.hrp.hr.leave.web;

import com.hrp.hr.leave.domain.CompOffRequest;
import com.hrp.hr.leave.service.CompOffService;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Compensatory off: claim time off for a weekend or holiday worked, and decide claims as manager or HR. */
@RestController
@RequestMapping("/api/v1/leave/comp-off")
public class CompOffController {

    private final CompOffService service;
    private final CurrentUserProvider users;

    public CompOffController(CompOffService service, CurrentUserProvider users) {
        this.service = service;
        this.users = users;
    }

    public record ClaimRequest(@NotNull LocalDate workDate, @NotNull BigDecimal days, @NotNull @Size(min = 1, max = 500) String reason) {}

    public record Decision(long version, @Size(max = 500) String comment) {}

    @GetMapping("/mine")
    public List<CompOffService.CompOffView> mine() {
        return service.mine(users.get());
    }

    @GetMapping("/pending")
    public List<CompOffService.CompOffView> pending() {
        return service.pendingForApprover(users.get());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CompOffService.CompOffView claim(@Valid @RequestBody ClaimRequest body) {
        CurrentUser user = users.get();
        CompOffRequest c = service.request(user, body.workDate(), body.days(), body.reason());
        return service.view(user, c);
    }

    @PostMapping("/{id}/approve")
    public CompOffService.CompOffView approve(@PathVariable UUID id, @Valid @RequestBody Decision body) {
        CurrentUser user = users.get();
        return service.view(user, service.decide(user, id, true, body.comment(), body.version()));
    }

    @PostMapping("/{id}/reject")
    public CompOffService.CompOffView reject(@PathVariable UUID id, @Valid @RequestBody Decision body) {
        CurrentUser user = users.get();
        return service.view(user, service.decide(user, id, false, body.comment(), body.version()));
    }

    @PostMapping("/{id}/cancel")
    public CompOffService.CompOffView cancel(@PathVariable UUID id, @Valid @RequestBody Decision body) {
        CurrentUser user = users.get();
        return service.view(user, service.cancel(user, id, body.version()));
    }
}
