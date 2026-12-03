package com.hrp.hr.leave.web;

import com.hrp.hr.leave.service.EncashmentService;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Leave encashment: employees ask to convert unused leave into pay; HR decides; HR sets which types can be encashed. */
@RestController
@RequestMapping("/api/v1/leave/encashment")
public class EncashmentController {

    private final EncashmentService service;
    private final CurrentUserProvider users;

    public EncashmentController(EncashmentService service, CurrentUserProvider users) {
        this.service = service;
        this.users = users;
    }

    public record EncashRequest(@NotNull UUID leaveTypeId, @NotNull BigDecimal days, @Size(max = 500) String reason) {}

    public record Decision(long version, @Size(max = 500) String comment) {}

    public record RuleRequest(boolean encashable, BigDecimal maxDaysPerYear, BigDecimal minBalance) {}

    @GetMapping("/options")
    public List<EncashmentService.Option> options() {
        return service.options(users.get());
    }

    @GetMapping("/mine")
    public List<EncashmentService.EncashmentView> mine() {
        return service.mine(users.get());
    }

    @GetMapping("/pending")
    public List<EncashmentService.EncashmentView> pending() {
        return service.pendingForApprover(users.get());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public EncashmentService.EncashmentView request(@Valid @RequestBody EncashRequest body) {
        CurrentUser user = users.get();
        return service.view(user, service.request(user, body.leaveTypeId(), body.days(), body.reason()));
    }

    @PostMapping("/{id}/approve")
    public EncashmentService.EncashmentView approve(@PathVariable UUID id, @Valid @RequestBody Decision body) {
        CurrentUser user = users.get();
        return service.view(user, service.decide(user, id, true, body.comment(), body.version()));
    }

    @PostMapping("/{id}/reject")
    public EncashmentService.EncashmentView reject(@PathVariable UUID id, @Valid @RequestBody Decision body) {
        CurrentUser user = users.get();
        return service.view(user, service.decide(user, id, false, body.comment(), body.version()));
    }

    @PostMapping("/{id}/cancel")
    public EncashmentService.EncashmentView cancel(@PathVariable UUID id, @Valid @RequestBody Decision body) {
        CurrentUser user = users.get();
        return service.view(user, service.cancel(user, id, body.version()));
    }

    @GetMapping("/rules")
    public List<EncashmentService.Rule> rules() {
        return service.rules(users.get());
    }

    @PutMapping("/rules/{leaveTypeId}")
    public EncashmentService.Rule updateRule(@PathVariable UUID leaveTypeId, @RequestBody RuleRequest body) {
        return service.updateRule(users.get(), leaveTypeId, body.encashable(), body.maxDaysPerYear(), body.minBalance());
    }
}
