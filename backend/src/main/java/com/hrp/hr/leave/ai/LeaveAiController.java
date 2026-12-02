package com.hrp.hr.leave.ai;

import com.hrp.hr.leave.domain.LeaveException;
import com.hrp.hr.leave.service.*;
import com.hrp.platform.ai.AiFeature;
import com.hrp.platform.ai.AiNarrator;
import com.hrp.platform.ai.tools.ToolContext;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/** AI features built on deterministic leave data: approval assistant, exception grouping and briefings. */
@RestController
@RequestMapping("/api/v1/ai")
public class LeaveAiController {

    private final LeaveReviewService review;
    private final LeaveExceptionService exceptions;
    private final BriefingService briefings;
    private final AiNarrator narrator;
    private final CurrentUserProvider users;
    private final com.hrp.hr.leave.engine.CalendarService calendars;

    public LeaveAiController(LeaveReviewService review, LeaveExceptionService exceptions, BriefingService briefings, AiNarrator narrator,
                             CurrentUserProvider users, com.hrp.hr.leave.engine.CalendarService calendars) {
        this.review = review;
        this.exceptions = exceptions;
        this.briefings = briefings;
        this.narrator = narrator;
        this.users = users;
        this.calendars = calendars;
    }

    public record Summary(String mode, String summary, String recommendation, List<String> notices) {}

    /** Approval assistant: narrates the deterministic review packet. Recommends review steps; never decides. */
    @PostMapping("/approvals/{requestId}/summary")
    @Transactional
    public Summary approvalSummary(@PathVariable UUID requestId) {
        CurrentUser user = users.get();
        if (!user.hasAny(Permissions.LEAVE_TEAM_DECIDE, Permissions.LEAVE_ORG_DECIDE)) throw ApiException.forbidden("Approval summaries are for approvers");
        LeaveReviewService.Review r = review.review(user, requestId);
        if (!r.canDecide()) throw ApiException.forbidden("You are not an approver for this request");
        List<String> failed = r.checks().stream().filter(c -> c.status() == LeaveValidationService.CheckStatus.FAIL).map(LeaveValidationService.PolicyCheck::message).toList();
        List<String> warnings = r.checks().stream().filter(c -> c.status() == LeaveValidationService.CheckStatus.WARN).map(LeaveValidationService.PolicyCheck::message).toList();
        long conflicts = r.staffing().stream().filter(StaffingConflictService.GroupDay::conflict).count();

        String deterministic = r.employee() + " requests " + r.chargeableDays().stripTrailingZeros().toPlainString() + " day(s) of " + r.leaveType()
                + " from " + r.startDate() + " to " + r.endDate() + ". " + r.outcome() + "."
                + (failed.isEmpty() ? "" : " Failing: " + String.join("; ", failed) + ".")
                + (warnings.isEmpty() ? "" : " Notes: " + String.join("; ", warnings) + ".")
                + r.balances().stream().map(b -> " " + b.year() + " balance after approval: " + b.availableAfter().stripTrailingZeros().toPlainString() + ".").collect(Collectors.joining())
                + (conflicts > 0 ? " Approving would breach the staffing threshold on " + conflicts + " day(s)." : " No staffing-threshold breaches.")
                + (r.missingInformation().isEmpty() ? "" : " Missing: " + String.join("; ", r.missingInformation()) + ".");
        String recommendation = !failed.isEmpty() ? "Resolve the failing checks before deciding; the system will block approval until they pass."
                : conflicts > 0 ? "Review team coverage for the flagged days before deciding."
                : !r.missingInformation().isEmpty() ? "Check the missing information before deciding."
                : "All configured checks passed; review any context you have and decide.";

        ToolContext ctx = new ToolContext(user, calendars.today(user.organizationId()));
        ctx.sensitive(r.employee());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("employee", r.employee());
        data.put("leaveType", r.leaveType());
        data.put("dates", r.startDate() + " to " + r.endDate() + " (" + r.portions() + ")");
        data.put("chargeableDays", r.chargeableDays().toPlainString());
        data.put("checks", r.checks().stream().map(c -> c.status() + ": " + c.message()).toList());
        data.put("balances", r.balances().stream().map(b -> b.year() + ": " + b.availableBefore() + " available, " + b.availableAfter() + " after").toList());
        data.put("staffing", r.staffing().stream().map(s -> s.date() + ": " + s.explanation() + (s.conflict() ? " (breach)" : "")).toList());
        data.put("missingInformation", r.missingInformation());
        data.put("otherPendingRequests", r.otherPendingRequests());
        AiNarrator.Narration n = narrator.narrate(user, AiFeature.APPROVAL_ASSISTANT,
                "Summarize this leave request for its approver in 2-4 sentences: dates, chargeable days, which checks passed or failed, balance impact, coverage and missing information. Do not recommend approval or rejection.",
                data, ctx);
        List<String> notices = new ArrayList<>();
        notices.add("The decision is yours; approval re-runs every check on the server.");
        if (!n.available()) notices.add(n.unavailableReason());
        return new Summary(n.available() ? "AI" : "DETERMINISTIC", n.available() ? n.text() : deterministic, recommendation, notices);
    }

    public record ExceptionGroup(String type, long count, String highestSeverity, String suggestedNextStep, List<String> examples) {}

    public record ExceptionSummary(String mode, String narrative, List<ExceptionGroup> groups, List<String> notices) {}

    private static final Map<String, String> NEXT_STEPS = Map.of(
            "PENDING_REVIEW_DEADLINE", "Remind the approvers or reassign; leave that has started while pending needs a decision first.",
            "UNASSIGNED_APPROVER", "Assign an active manager in Employees, or decide the requests as HR.",
            "MISSING_DOCUMENT", "Ask the employees to attach the required document; approval stays blocked until then.",
            "POLICY_VALIDATION_FAILURE", "Open each request to see the failing check (often balance or employment dates) and contact the employee.",
            "POTENTIAL_DUPLICATE", "Compare with the earlier rejected request and its decision comment before deciding.",
            "STAFFING_CONFLICT", "Review coverage with the team's manager before approving.",
            "LARGE_ADJUSTMENT", "Have a second HR administrator verify the adjustment reason and ledger entry.",
            "BALANCE_DISCREPANCY", "Run reconciliation and investigate the ledger for the affected balance.");

    @PostMapping("/exceptions/summary")
    @Transactional
    public ExceptionSummary exceptionSummary() {
        CurrentUser user = users.require(Permissions.LEAVE_EXCEPTION_MANAGE);
        List<LeaveException> open = exceptions.list(user, List.of(LeaveException.Status.OPEN, LeaveException.Status.ACKNOWLEDGED), null);
        Map<String, List<LeaveException>> byType = open.stream().collect(Collectors.groupingBy(LeaveException::getType, LinkedHashMap::new, Collectors.toList()));
        List<ExceptionGroup> groups = byType.entrySet().stream().map(e -> new ExceptionGroup(e.getKey(), e.getValue().size(),
                        e.getValue().stream().map(LeaveException::getSeverity).max(Comparator.naturalOrder()).orElseThrow().name(),
                        NEXT_STEPS.getOrDefault(e.getKey(), "Review each item."), e.getValue().stream().limit(3).map(LeaveException::getTitle).toList()))
                .sorted(Comparator.comparing(ExceptionGroup::highestSeverity, Comparator.comparingInt(s -> -LeaveException.Severity.valueOf(s).ordinal()))
                        .thenComparing(ExceptionGroup::count, Comparator.reverseOrder())).toList();
        String deterministic = open.isEmpty() ? "No open exceptions." : open.size() + " open exception(s) in " + groups.size() + " group(s). Start with "
                + groups.get(0).type().toLowerCase().replace('_', ' ') + " (" + groups.get(0).count() + ", " + groups.get(0).highestSeverity().toLowerCase() + " severity).";
        ToolContext ctx = new ToolContext(user, calendars.today(user.organizationId()));
        Map<String, Object> data = Map.of("groups", groups.stream().map(g -> Map.of("type", g.type(), "count", g.count(), "severity", g.highestSeverity(),
                "suggestedStep", g.suggestedNextStep())).toList());
        List<String> notices = new ArrayList<>(List.of("Exceptions are detected by fixed rules; they describe data conditions, not people."));
        AiNarrator.Narration n = open.isEmpty() ? new AiNarrator.Narration(null, null) : narrator.narrate(user, AiFeature.EXCEPTION_SUMMARY,
                "Write a short prioritized overview of these exception groups for an HR administrator, using the suggested steps.", data, ctx);
        if (!open.isEmpty() && !n.available()) notices.add(n.unavailableReason());
        return new ExceptionSummary(n.available() ? "AI" : "DETERMINISTIC", n.available() ? n.text() : deterministic, groups, notices);
    }

    // ------------------------------------------------------------ briefings

    public record SubscriptionRequest(boolean enabled, @Pattern(regexp = "DAILY|WEEKLY") String frequency, @Pattern(regexp = "TEAM|ORG") String scope) {}

    @GetMapping("/briefing/preview")
    @Transactional
    public BriefingService.Briefing preview(@RequestParam(defaultValue = "DAILY") String frequency, @RequestParam(defaultValue = "TEAM") String scope) {
        CurrentUser user = users.get();
        return briefings.build(user, frequency, LeaveAccess.Scope.valueOf(scope), true);
    }

    @GetMapping("/briefing/subscription")
    public BriefingService.Subscription subscription() {
        return briefings.subscription(users.get());
    }

    @PutMapping("/briefing/subscription")
    public BriefingService.Subscription subscribe(@Valid @RequestBody SubscriptionRequest body) {
        return briefings.subscribe(users.get(), body.enabled(), body.frequency(), body.scope());
    }

    static String days(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
