package com.hrp.hr.leave.web;

import com.hrp.hr.leave.service.ApprovalRouting;
import com.hrp.hr.leave.service.LeaveRequestService;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Multi-level approval chain configuration, out-of-office delegation and the approver's own status. */
@RestController
@RequestMapping("/api/v1/leave")
public class ApprovalController {

    private final ApprovalRouting routing;
    private final LeaveRequestService requests;
    private final CurrentUserProvider users;

    public ApprovalController(ApprovalRouting routing, LeaveRequestService requests, CurrentUserProvider users) {
        this.routing = routing;
        this.requests = requests;
        this.users = users;
    }

    public record StepRequest(@NotNull ApprovalRouting.Approver approver, @DecimalMin("0.5") @DecimalMax("366") BigDecimal minDays) {}

    public record ChainRequest(@NotNull @Size(min = 1, max = ApprovalRouting.MAX_STEPS) List<@Valid StepRequest> steps) {}

    public record StepView(int stepNo, ApprovalRouting.Approver approver, String label, BigDecimal minDays) {}

    /** @param configured false while the organization still uses the default single step */
    public record ChainView(boolean configured, List<StepView> steps) {}

    public record DelegationRequest(@NotNull UUID delegateUserId, @NotNull LocalDate startDate, @NotNull LocalDate endDate) {}

    public record ApproverStatus(boolean approver, int pending, List<ApprovalRouting.Delegation> delegations) {}

    /** Readable by everyone: employees see who will approve their requests. */
    @GetMapping("/config/approval-chain")
    public ChainView chain() {
        CurrentUser user = users.get();
        List<ApprovalRouting.Step> steps = routing.steps(user.organizationId());
        if (steps.isEmpty()) {
            return new ChainView(false, List.of(view(new ApprovalRouting.Step(1, ApprovalRouting.Approver.DEPARTMENT_HR, null))));
        }
        return new ChainView(true, steps.stream().map(ApprovalController::view).toList());
    }

    @PutMapping("/config/approval-chain")
    public ChainView updateChain(@Valid @RequestBody ChainRequest body) {
        CurrentUser user = users.require(Permissions.LEAVE_CONFIG_MANAGE);
        List<ApprovalRouting.Step> saved = routing.replaceSteps(user,
                body.steps().stream().map(s -> new ApprovalRouting.Step(0, s.approver(), s.minDays())).toList());
        return new ChainView(true, saved.stream().map(ApprovalController::view).toList());
    }

    @GetMapping("/approvals/me")
    @Transactional(readOnly = true)
    public ApproverStatus me() {
        CurrentUser user = users.get();
        boolean approver = routing.isApprover(user);
        return new ApproverStatus(approver, approver ? requests.pendingForApprover(user).size() : 0, routing.delegations(user));
    }

    @GetMapping("/approvals/delegate-candidates")
    public List<ApprovalRouting.Candidate> candidates() {
        return routing.candidates(users.get());
    }

    @PostMapping("/approvals/delegations")
    @ResponseStatus(HttpStatus.CREATED)
    public ApprovalRouting.Delegation delegate(@Valid @RequestBody DelegationRequest body) {
        return routing.delegate(users.get(), body.delegateUserId(), body.startDate(), body.endDate());
    }

    @DeleteMapping("/approvals/delegations/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable UUID id) {
        routing.revoke(users.get(), id);
    }

    private static StepView view(ApprovalRouting.Step s) {
        return new StepView(s.stepNo(), s.approver(), s.approver().label, s.minDays());
    }
}
