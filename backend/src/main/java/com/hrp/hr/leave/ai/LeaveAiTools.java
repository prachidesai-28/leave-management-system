package com.hrp.hr.leave.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.LeaveModule;
import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.hr.leave.service.*;
import com.hrp.platform.ai.AiFeature;
import com.hrp.platform.ai.actions.AiActionProposal;
import com.hrp.platform.ai.actions.AiActionService;
import com.hrp.platform.ai.tools.AiTool;
import com.hrp.platform.ai.tools.ToolContext;
import com.hrp.platform.ai.tools.ToolInputs;
import com.hrp.platform.ai.tools.ToolOutput;
import com.hrp.platform.ai.tools.ToolOutput.Column;
import com.hrp.platform.ai.tools.ToolOutput.Evidence;
import com.hrp.platform.ai.tools.ToolOutput.Link;
import com.hrp.platform.reporting.ReportParams;
import com.hrp.platform.reporting.ReportRegistry;
import com.hrp.platform.reporting.ReportResult;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

import static com.hrp.platform.ai.tools.ToolInputs.*;

/**
 * Authorized AI tools for the leave module. Each tool validates input, enforces the caller's scope via
 * LeaveAccess/report permissions, uses the deterministic services for every figure, and minimizes data
 * (medical reasons and documents are never returned).
 */
@Configuration
public class LeaveAiTools {

    private static final Set<String> REPORT_IDS = Set.of("leave.utilization.monthly", "leave.department.summary", "leave.status.summary",
            "leave.outstanding.approvals", "leave.balances", "leave.upcoming.absences", "leave.period.comparison");

    private final LeaveToolSupport support;
    private final BalanceLedgerService ledger;
    private final LeaveRequestRepository requests;
    private final LeaveRequestService requestService;
    private final LeaveAccess access;
    private final EmployeeDirectory directory;
    private final LeavePolicyRepository policies;
    private final PolicyDocumentService policyDocs;
    private final LeaveValidationService validation;
    private final StaffingConflictService staffing;
    private final ReportRegistry reports;
    private final LeaveExceptionService exceptions;
    private final AbsenceIndex absences;
    private final CalendarService calendars;
    private final AiActionService actions;
    private final TransactionTemplate tx;
    private final LeaveTypeRepository leaveTypes;

    public LeaveAiTools(LeaveTypeRepository leaveTypes, LeaveToolSupport support, BalanceLedgerService ledger, LeaveRequestRepository requests,
                        LeaveRequestService requestService, LeaveAccess access, EmployeeDirectory directory,
                        LeavePolicyRepository policies, PolicyDocumentService policyDocs, LeaveValidationService validation,
                        StaffingConflictService staffing, ReportRegistry reports, LeaveExceptionService exceptions,
                        AbsenceIndex absences, CalendarService calendars, AiActionService actions, PlatformTransactionManager txManager) {
        this.leaveTypes = leaveTypes;
        this.support = support;
        this.ledger = ledger;
        this.requests = requests;
        this.requestService = requestService;
        this.access = access;
        this.directory = directory;
        this.policies = policies;
        this.policyDocs = policyDocs;
        this.validation = validation;
        this.staffing = staffing;
        this.reports = reports;
        this.exceptions = exceptions;
        this.absences = absences;
        this.calendars = calendars;
        this.actions = actions;
        this.tx = new TransactionTemplate(txManager);
    }

    private AiTool tool(String name, String description, Map<String, Object> schema, AiFeature feature, List<String> perms,
                        BiFunction<ToolContext, JsonNode, ToolOutput> fn) {
        return new AiTool() {
            public String name() { return name; }
            public String description() { return description; }
            public Map<String, Object> inputSchema() { return schema; }
            public String moduleId() { return LeaveModule.ID; }
            public AiFeature feature() { return feature; }
            public List<String> anyPermission() { return perms; }
            public ToolOutput execute(ToolContext ctx, JsonNode input) {
                @SuppressWarnings("unchecked") Set<String> keys = ((Map<String, Object>) schema.get("properties")).keySet();
                onlyKeys(input, keys);
                return tx.execute(s -> fn.apply(ctx, input));
            }
        };
    }

    private static String d(BigDecimal v) {
        return v == null ? "0" : v.stripTrailingZeros().toPlainString();
    }

    private static Map<String, Object> period(LocalDate from, LocalDate to) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("from", from.toString());
        m.put("to", to.toString());
        return m;
    }

    // ------------------------------------------------------------------ balances

    @Bean
    public AiTool myLeaveBalanceTool() {
        return tool("get_my_leave_balance", "Get the signed-in user's own leave balances (entitled, used, pending, available) per leave type from the ledger.",
                schema(Map.of("year", integerProp("Leave year, default current year"))), AiFeature.COPILOT, List.of(Permissions.LEAVE_SELF),
                (ctx, in) -> {
                    CurrentUser u = ctx.user();
                    if (u.employeeId() == null) throw new InvalidToolInput("No employee profile is linked to this account");
                    int year = integer(in, "year", 2000, 2100).orElse(calendars.leaveYear(u.organizationId()).of(ctx.today()));
                    return balanceOutput(ctx, u.employeeId(), "your", year);
                });
    }

    @Bean
    public AiTool employeeLeaveBalanceTool() {
        return tool("get_employee_leave_balance", "Get leave balances for an employee in the user's authorized team or organization.",
                schema(Map.of("employee", string("Employee full name or employee code"), "year", integerProp("Leave year")), "employee"),
                AiFeature.COPILOT, List.of(Permissions.LEAVE_TEAM_READ, Permissions.LEAVE_ORG_READ),
                (ctx, in) -> {
                    EmployeeRef e = support.employee(ctx, requiredStr(in, "employee", 120));
                    int year = integer(in, "year", 2000, 2100).orElse(calendars.leaveYear(ctx.user().organizationId()).of(ctx.today()));
                    return balanceOutput(ctx, e.id(), e.fullName() + "'s", year);
                });
    }

    private ToolOutput balanceOutput(ToolContext ctx, UUID employeeId, String whose, int year) {
        LocalDate asOf = calendars.leaveYear(ctx.user().organizationId()).asOf(year, ctx.today());
        List<BalanceLedgerService.BalanceView> list = ledger.balancesFor(ctx.user().organizationId(), employeeId, year, asOf);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (BalanceLedgerService.BalanceView b : list) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("leaveType", b.leaveTypeCode() + " " + b.leaveTypeName());
            r.put("entitled", d(b.entitled()));
            r.put("used", d(b.consumed()));
            r.put("pending", d(b.reserved()));
            r.put("available", d(b.available()));
            r.put("accrual", b.accrualMethod());
            rows.add(r);
        }
        String summary = "As of " + asOf + ", " + whose + " " + year + " balances: " + list.stream()
                .map(b -> b.leaveTypeCode() + " " + d(b.available()) + " available (" + d(b.consumed()) + " used, " + d(b.reserved()) + " pending of " + d(b.entitled()) + ")")
                .collect(Collectors.joining("; ")) + ".";
        Evidence ev = new Evidence("get_leave_balance", "Leave balances " + year, null, Map.of("asOf", asOf.toString()), Map.of(),
                List.of(new Column("leaveType", "Type"), new Column("entitled", "Entitled"), new Column("used", "Used"),
                        new Column("pending", "Pending"), new Column("available", "Available")), rows, null, null);
        return ToolOutput.of(summary, Map.of("year", year, "asOf", asOf.toString(), "balances", rows), ev, List.of(new Link("My leave", "/leave/requests")));
    }

    // ------------------------------------------------------------------ requests

    @Bean
    public AiTool leaveSummaryTool() {
        return tool("get_leave_summary", "Counts of leave requests by status and approved leave days by type for a period, within the user's authorized scope.",
                schema(Map.of("from", dateProp("Period start, default first day of this month"), "to", dateProp("Period end, default last day of this month"),
                        "scope", enumProp("TEAM or ORG; defaults to the widest scope the user has", List.of("TEAM", "ORG")))),
                AiFeature.COPILOT, List.of(Permissions.LEAVE_TEAM_READ, Permissions.LEAVE_ORG_READ),
                (ctx, in) -> {
                    LocalDate from = date(in, "from").orElse(ctx.today().withDayOfMonth(1));
                    LocalDate to = date(in, "to").orElse(ctx.today().withDayOfMonth(ctx.today().lengthOfMonth()));
                    if (to.isBefore(from) || to.isAfter(from.plusDays(400))) throw new InvalidToolInput("Invalid period");
                    LeaveAccess.Scope scope = support.scope(ctx.user(), oneOf(in, "scope", List.of("TEAM", "ORG")));
                    Optional<Set<UUID>> ids = access.employeesForScope(ctx.user(), scope);
                    AbsenceIndex.Snapshot snap = absences.load(ctx.user().organizationId(), ids,
                            List.of(LeaveStatus.PENDING, LeaveStatus.APPROVED, LeaveStatus.REJECTED, LeaveStatus.CANCELLED), from, to, null, null);
                    Map<String, Long> byStatus = new TreeMap<>();
                    snap.requests().forEach(r -> byStatus.merge(r.getStatus().name(), 1L, Long::sum));
                    Map<String, BigDecimal> approvedDays = new TreeMap<>();
                    snap.days().stream().filter(dd -> dd.request().getStatus() == LeaveStatus.APPROVED)
                            .forEach(dd -> approvedDays.merge(dd.type().getCode(), dd.amount(), BigDecimal::add));
                    long pendingNow = requestService.pendingForApprover(ctx.user()).size();
                    Map<String, Object> facts = new LinkedHashMap<>();
                    facts.put("Requests overlapping period", snap.requests().size());
                    byStatus.forEach((k, v) -> facts.put(k.charAt(0) + k.substring(1).toLowerCase(), v));
                    approvedDays.forEach((k, v) -> facts.put(k + " approved days", d(v)));
                    facts.put("Awaiting your decision now", pendingNow);
                    String summary = "For " + from + " to " + to + " (" + scope.name().toLowerCase() + " scope): " + snap.requests().size()
                            + " request(s) overlap the period — " + byStatus.entrySet().stream().map(e -> e.getValue() + " " + e.getKey().toLowerCase()).collect(Collectors.joining(", "))
                            + (approvedDays.isEmpty() ? "" : ". Approved days: " + approvedDays.entrySet().stream().map(e -> e.getKey() + " " + d(e.getValue())).collect(Collectors.joining(", ")))
                            + ". " + pendingNow + " request(s) currently await your decision.";
                    Map<String, Object> model = new LinkedHashMap<>();
                    model.put("period", period(from, to));
                    model.put("scope", scope.name());
                    model.put("requestsByStatus", byStatus);
                    model.put("approvedDaysByType", approvedDays.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> d(e.getValue()))));
                    model.put("pendingAwaitingUserDecision", pendingNow);
                    return ToolOutput.of(summary, model, new Evidence("get_leave_summary", "Leave summary", null, period(from, to),
                            Map.of("scope", scope.name()), null, null, facts, null), List.of(new Link("Approvals", "/leave/approvals"), new Link("Reports", "/leave/reports")));
                });
    }

    @Bean
    public AiTool searchLeaveRequestsTool() {
        return tool("search_leave_requests", "List leave requests the user is authorized to see, filtered by status, period, leave type or employee. Reasons for medical leave are never included.",
                schema(Map.of("status", enumProp("Request status", List.of("PENDING", "APPROVED", "REJECTED", "CANCELLED")),
                        "from", dateProp("Overlapping period start"), "to", dateProp("Overlapping period end"),
                        "leaveType", string("Leave type code, e.g. CL, SL, EL"), "employee", string("Employee name or code"),
                        "scope", enumProp("SELF, TEAM or ORG", List.of("SELF", "TEAM", "ORG")), "limit", integerProp("Max rows (1-50, default 20)"))),
                AiFeature.COPILOT, List.of(Permissions.LEAVE_SELF, Permissions.LEAVE_TEAM_READ, Permissions.LEAVE_ORG_READ),
                (ctx, in) -> {
                    CurrentUser u = ctx.user();
                    LeaveAccess.Scope scope = support.scope(u, oneOf(in, "scope", List.of("SELF", "TEAM", "ORG")));
                    Optional<Set<UUID>> ids = access.employeesForScope(u, scope);
                    if (scope == LeaveAccess.Scope.TEAM && u.employeeId() != null) {
                        Set<UUID> s = new HashSet<>(ids.orElse(Set.of()));
                        s.add(u.employeeId());
                        ids = Optional.of(s);
                    }
                    Optional<String> employee = str(in, "employee", 120);
                    if (employee.isPresent()) {
                        EmployeeRef e = support.employee(ctx, employee.get());
                        if (ids.isPresent() && !ids.get().contains(e.id())) throw new InvalidToolInput("That employee is outside the requested scope");
                        ids = Optional.of(Set.of(e.id()));
                    }
                    LocalDate from = date(in, "from").orElse(LocalDate.of(2000, 1, 1));
                    LocalDate to = date(in, "to").orElse(LocalDate.of(2100, 12, 31));
                    Optional<LeaveStatus> status = enumOf(in, "status", LeaveStatus.class);
                    UUID typeId = str(in, "leaveType", 40).map(t -> support.type(u, t).getId()).orElse(null);
                    int limit = integer(in, "limit", 1, 50).orElse(20);
                    List<LeaveStatus> statuses = status.map(List::of).orElse(List.of(LeaveStatus.PENDING, LeaveStatus.APPROVED, LeaveStatus.REJECTED, LeaveStatus.CANCELLED));
                    List<LeaveRequest> found = ids.map(s -> s.isEmpty() ? List.<LeaveRequest>of() : requests.findInRangeForEmployees(u.organizationId(), s, statuses, from, to))
                            .orElseGet(() -> requests.findInRange(u.organizationId(), statuses, from, to)).stream()
                            .filter(r -> typeId == null || typeId.equals(r.getLeaveTypeId()))
                            .sorted(Comparator.comparing(LeaveRequest::getStartDate)).toList();
                    Map<UUID, EmployeeRef> emps = directory.byIds(u.organizationId(), found.stream().map(LeaveRequest::getEmployeeId).collect(Collectors.toSet()));
                    Map<UUID, String> typeCodes = new HashMap<>();
                    List<Map<String, Object>> rows = new ArrayList<>();
                    for (LeaveRequest r : found.stream().limit(limit).toList()) {
                        EmployeeRef e = emps.get(r.getEmployeeId());
                        if (e != null) support.register(ctx, e);
                        String code = typeCodes.computeIfAbsent(r.getLeaveTypeId(), id -> codeOf(u, id));
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("employee", e == null ? "?" : e.fullName());
                        row.put("department", e == null ? null : e.departmentName());
                        row.put("leaveType", code);
                        row.put("start", r.getStartDate().toString());
                        row.put("end", r.getEndDate().toString());
                        row.put("days", d(r.getChargeableDays()));
                        row.put("status", r.getStatus().name());
                        row.put("requestId", r.getId().toString());
                        rows.add(row);
                    }
                    String summary = found.isEmpty() ? "No matching leave requests were found in your " + scope.name().toLowerCase() + " scope."
                            : found.size() + " matching request(s)" + (found.size() > limit ? " (showing " + limit + ")" : "") + ": "
                            + rows.stream().limit(8).map(r -> r.get("employee") + " " + r.get("leaveType") + " " + r.get("start") + "→" + r.get("end") + " (" + r.get("status").toString().toLowerCase() + ")").collect(Collectors.joining("; ")) + ".";
                    Map<String, Object> filters = new LinkedHashMap<>();
                    filters.put("scope", scope.name());
                    status.ifPresent(s -> filters.put("status", s.name()));
                    str(in, "leaveType", 40).ifPresent(t -> filters.put("leaveType", t));
                    List<Link> links = rows.stream().limit(5).map(r -> new Link("Open " + r.get("employee") + " " + r.get("start"), "/leave/requests/" + r.get("requestId"))).toList();
                    return ToolOutput.of(summary, Map.of("total", found.size(), "requests", rows),
                            new Evidence("search_leave_requests", "Leave requests", null, in.has("from") || in.has("to") ? period(from, to) : null, filters,
                                    List.of(new Column("employee", "Employee"), new Column("leaveType", "Type"), new Column("start", "Start"),
                                            new Column("end", "End"), new Column("days", "Days"), new Column("status", "Status")), rows, null, null), links);
                });
    }

    private String codeOf(CurrentUser u, UUID typeId) {
        return leaveTypes.findByIdAndOrganizationId(typeId, u.organizationId()).map(LeaveType::getCode).orElse("?");
    }

    @Bean
    public AiTool pendingApprovalsTool() {
        return tool("get_pending_approvals", "Pending leave requests awaiting a decision, oldest first, with age. HR may filter by the approving manager's name.",
                schema(Map.of("manager", string("Optional manager name (HR only)"))),
                AiFeature.APPROVAL_ASSISTANT, List.of(Permissions.LEAVE_TEAM_DECIDE, Permissions.LEAVE_ORG_DECIDE),
                (ctx, in) -> {
                    CurrentUser u = ctx.user();
                    List<LeaveRequest> pending = requestService.pendingForApprover(u);
                    Optional<String> manager = str(in, "manager", 120);
                    if (manager.isPresent()) {
                        if (!u.has(Permissions.LEAVE_ORG_READ)) throw new InvalidToolInput("Filtering by manager requires organization access");
                        EmployeeRef m = support.employee(ctx, manager.get());
                        Set<UUID> reports = directory.directReports(u.organizationId(), m.id()).stream().map(EmployeeRef::id).collect(Collectors.toSet());
                        pending = requests.findByOrganizationIdAndStatusOrderBySubmittedAtAsc(u.organizationId(), LeaveStatus.PENDING)
                                .stream().filter(r -> reports.contains(r.getEmployeeId())).toList();
                    }
                    Map<UUID, EmployeeRef> emps = directory.byIds(u.organizationId(), pending.stream().map(LeaveRequest::getEmployeeId).toList());
                    List<Map<String, Object>> rows = new ArrayList<>();
                    for (LeaveRequest r : pending) {
                        EmployeeRef e = emps.get(r.getEmployeeId());
                        if (e != null) support.register(ctx, e);
                        long ageHours = r.getSubmittedAt() == null ? 0 : java.time.Duration.between(r.getSubmittedAt(), java.time.Instant.now()).toHours();
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("employee", e == null ? "?" : e.fullName());
                        row.put("leaveType", codeOf(u, r.getLeaveTypeId()));
                        row.put("start", r.getStartDate().toString());
                        row.put("end", r.getEndDate().toString());
                        row.put("days", d(r.getChargeableDays()));
                        row.put("ageHours", ageHours);
                        row.put("requestId", r.getId().toString());
                        rows.add(row);
                    }
                    String summary = rows.isEmpty() ? "There are no pending requests " + (manager.isPresent() ? "for that manager's team." : "awaiting your decision.")
                            : rows.size() + " pending request(s): " + rows.stream().limit(8).map(r -> r.get("employee") + " " + r.get("leaveType") + " " + r.get("start")
                            + " (" + r.get("days") + "d, waiting " + r.get("ageHours") + "h)").collect(Collectors.joining("; ")) + ".";
                    return ToolOutput.of(summary, Map.of("pending", rows), new Evidence("get_pending_approvals", "Pending approvals", null,
                            Map.of("asOf", ctx.today().toString()), manager.map(m -> Map.<String, Object>of("manager", m)).orElse(Map.of()),
                            List.of(new Column("employee", "Employee"), new Column("leaveType", "Type"), new Column("start", "Start"),
                                    new Column("end", "End"), new Column("days", "Days"), new Column("ageHours", "Waiting (h)")), rows, null, null),
                            List.of(new Link("Open approvals", "/leave/approvals")));
                });
    }

    // ------------------------------------------------------------------ policy

    @Bean
    public AiTool leavePolicyTool() {
        return tool("get_leave_policy", "Get the configured, versioned rules for a leave type (allocation, accrual, carry-forward, notice, documents, cancellation) with effective dates.",
                schema(Map.of("leaveType", string("Leave type code or name, e.g. EL or Earned Leave")), "leaveType"),
                AiFeature.POLICY_QA, List.of(Permissions.LEAVE_SELF, Permissions.LEAVE_TEAM_READ, Permissions.LEAVE_ORG_READ),
                (ctx, in) -> {
                    LeaveType t = support.type(ctx.user(), requiredStr(in, "leaveType", 60));
                    LeavePolicy p = policies.findEffective(t.getId(), ctx.today()).stream().findFirst()
                            .orElseThrow(() -> new InvalidToolInput("No policy is in effect for " + t.getName()));
                    Map<String, Object> rules = new LinkedHashMap<>();
                    rules.put("Annual allocation (days)", d(p.getAnnualAllocation()));
                    rules.put("Accrual", p.getAccrualMethod() == AccrualMethod.MONTHLY ? "Monthly (" + d(p.getAnnualAllocation().divide(BigDecimal.valueOf(12), 2, java.math.RoundingMode.HALF_UP)) + "/month)" : "Credited upfront on 1 January");
                    rules.put("Prorated for joiners", p.isProrateOnJoin() ? "Yes" : "No");
                    rules.put("Carry-forward cap", d(p.getCarryForwardMax()));
                    rules.put("Carry-forward expiry", p.getCarryForwardExpiryMonths() == null ? "None" : p.getCarryForwardExpiryMonths() + " month(s) into the new year");
                    rules.put("Minimum notice (days)", p.getMinNoticeDays());
                    rules.put("Max days per request", p.getMaxConsecutiveDays() == null ? "No limit" : d(p.getMaxConsecutiveDays()));
                    rules.put("Document required beyond (days)", p.getDocumentRequiredAfterDays() == null ? "Never" : d(p.getDocumentRequiredAfterDays()));
                    rules.put("Weekends/holidays charged", p.isCountNonWorkingDays() ? "Yes" : "No");
                    rules.put("Past dates allowed", p.isAllowBackdated() ? "Yes (up to 60 days)" : "No");
                    rules.put("Cancel after approval", p.isAllowCancelAfterApproval() ? "Yes, before the leave starts" : "No (contact HR)");
                    rules.put("Half days", t.isAllowHalfDay() ? "Allowed" : "Not allowed");
                    String summary = t.getName() + " (" + t.getCode() + "), policy v" + p.getVersionNo() + " effective " + p.getEffectiveFrom() + ": "
                            + rules.entrySet().stream().map(e -> e.getKey() + ": " + e.getValue()).collect(Collectors.joining("; ")) + ".";
                    Map<String, Object> per = new LinkedHashMap<>();
                    per.put("policyVersion", p.getVersionNo());
                    per.put("effectiveFrom", p.getEffectiveFrom().toString());
                    if (p.getEffectiveTo() != null) per.put("effectiveTo", p.getEffectiveTo().toString());
                    return ToolOutput.of(summary, Map.of("leaveType", t.getCode(), "policy", per, "rules", rules),
                            new Evidence("get_leave_policy", t.getName() + " policy (configured rules)", null, per, Map.of(), null, null, rules, null),
                            List.of(new Link("Leave policies", "/leave/policies")));
                });
    }

    @Bean
    public AiTool searchPolicyDocumentsTool() {
        return tool("search_policy_documents", "Search the organization's published leave policy documents and return the most relevant sections with title, version and effective date.",
                schema(Map.of("query", string("What to look for, e.g. 'carry forward expiry' or 'medical certificate'")), "query"),
                AiFeature.POLICY_QA, List.of(Permissions.LEAVE_SELF, Permissions.LEAVE_TEAM_READ, Permissions.LEAVE_ORG_READ),
                (ctx, in) -> {
                    String query = requiredStr(in, "query", 300);
                    List<PolicyDocumentService.SectionHit> hits = policyDocs.search(ctx.user().organizationId(), query, 3);
                    List<ToolOutput.Source> sources = hits.stream().map(h -> new ToolOutput.Source(h.documentTitle(), h.versionLabel(),
                            h.effectiveFrom().toString(), h.anchor(), h.heading(), h.body().length() > 700 ? h.body().substring(0, 700) + "…" : h.body())).toList();
                    String summary = hits.isEmpty() ? "The published policy documents don't cover this. Please contact HR."
                            : "From " + hits.get(0).documentTitle() + " v" + hits.get(0).versionLabel() + " (effective " + hits.get(0).effectiveFrom() + "), section \""
                            + hits.get(0).heading() + "\": " + hits.get(0).body();
                    List<Map<String, Object>> modelHits = hits.stream().map(h -> Map.<String, Object>of("document", h.documentTitle(), "version", h.versionLabel(),
                            "effectiveFrom", h.effectiveFrom().toString(), "section", h.heading(), "text", h.body())).toList();
                    return ToolOutput.of(summary, Map.of("query", query, "sections", modelHits, "found", !hits.isEmpty()),
                            new Evidence("search_policy_documents", "Policy sources", null, null, Map.of("query", query), null, null, null, sources),
                            List.of(new Link("Read the full policy", "/leave/policies")));
                });
    }

    @Bean
    public AiTool checkLeaveRequestTool() {
        return tool("check_leave_request", "Check whether the signed-in user could request a given leave (chargeable days, balance, every policy check with reasons). Does not submit anything.",
                schema(Map.of("leaveType", string("Leave type code"), "startDate", dateProp("First day"), "endDate", dateProp("Last day"),
                        "startPortion", enumProp("FULL or SECOND_HALF (or FIRST_HALF for a single day)", List.of("FULL", "FIRST_HALF", "SECOND_HALF")),
                        "endPortion", enumProp("FULL or FIRST_HALF (or SECOND_HALF for a single day)", List.of("FULL", "FIRST_HALF", "SECOND_HALF"))),
                        "leaveType", "startDate", "endDate"),
                AiFeature.POLICY_QA, List.of(Permissions.LEAVE_SELF),
                (ctx, in) -> {
                    CurrentUser u = ctx.user();
                    if (u.employeeId() == null) throw new InvalidToolInput("No employee profile is linked to this account");
                    LeaveType t = support.type(u, requiredStr(in, "leaveType", 60));
                    LocalDate s = date(in, "startDate").orElseThrow();
                    LocalDate e = date(in, "endDate").orElseThrow();
                    DayPortion sp = enumOf(in, "startPortion", DayPortion.class).orElse(DayPortion.FULL);
                    DayPortion ep = enumOf(in, "endPortion", DayPortion.class).orElse(s.equals(e) ? sp : DayPortion.FULL);
                    LeaveValidationService.Evaluation ev = requestService.preview(u, new LeaveRequestService.RequestInput(t.getId(), s, e, sp, ep, null), null);
                    List<Map<String, Object>> checks = ev.checks().stream().map(c -> Map.<String, Object>of("check", c.code(), "result", c.status().name(), "message", c.message())).toList();
                    String summary = (ev.valid() ? "This request would pass all blocking checks" : "This request would be rejected by validation") + ". "
                            + (ev.calculation() == null ? "" : "Chargeable days: " + d(ev.calculation().chargeableDays()) + ". ")
                            + ev.checks().stream().filter(c -> c.status() != LeaveValidationService.CheckStatus.PASS).map(LeaveValidationService.PolicyCheck::message).collect(Collectors.joining(" "));
                    Map<String, Object> facts = new LinkedHashMap<>();
                    facts.put("Valid", ev.valid() ? "Yes" : "No");
                    if (ev.calculation() != null) {
                        facts.put("Chargeable days", d(ev.calculation().chargeableDays()));
                        facts.put("Weekend/holiday days excluded", ev.calculation().nonWorkingDaysExcluded());
                    }
                    ev.balances().forEach(b -> facts.put(b.year() + " balance after", d(b.availableAfter())));
                    return ToolOutput.of(summary, Map.of("valid", ev.valid(), "checks", checks, "chargeableDays", ev.calculation() == null ? "0" : d(ev.calculation().chargeableDays())),
                            new Evidence("check_leave_request", "Validation of " + t.getCode() + " " + s + " to " + e, null, period(s, e), Map.of("leaveType", t.getCode()),
                                    List.of(new Column("check", "Check"), new Column("result", "Result"), new Column("message", "Detail")), checks, facts, null),
                            List.of(new Link("Apply for leave", "/leave/requests")));
                });
    }

    // ------------------------------------------------------------------ staffing, reports, exceptions

    @Bean
    public AiTool staffingConflictsTool() {
        return tool("get_staffing_conflicts", "Find days where absences breach configured staffing thresholds or several people are off at once, with counts and thresholds.",
                schema(Map.of("from", dateProp("Start, default today"), "to", dateProp("End, default 14 days from start"),
                        "scope", enumProp("TEAM or ORG", List.of("TEAM", "ORG")), "includePending", boolProp("Count pending requests too (default true)"))),
                AiFeature.COPILOT, List.of(Permissions.LEAVE_TEAM_READ, Permissions.LEAVE_ORG_READ),
                (ctx, in) -> {
                    LocalDate from = date(in, "from").orElse(ctx.today());
                    LocalDate to = date(in, "to").orElse(from.plusDays(13));
                    LeaveAccess.Scope scope = support.scope(ctx.user(), oneOf(in, "scope", List.of("TEAM", "ORG")));
                    boolean pending = bool(in, "includePending").orElse(true);
                    StaffingConflictService.Summary s = staffing.analyze(ctx.user(), scope, from, to, pending, null);
                    List<Map<String, Object>> rows = new ArrayList<>();
                    for (StaffingConflictService.GroupDay g : s.overlaps()) {
                        g.absentEmployees().forEach(ctx::sensitive);
                        Map<String, Object> r = new LinkedHashMap<>();
                        r.put("date", g.date().toString());
                        r.put("group", g.groupName());
                        r.put("absent", d(g.absent()));
                        r.put("headcount", g.headcount());
                        r.put("absentPercent", d(g.absentPercent()));
                        r.put("threshold", g.thresholdPercent() == null ? "none" : d(g.thresholdPercent()) + "%");
                        r.put("breach", g.conflict() ? "yes" : "no");
                        r.put("who", String.join(", ", g.absentEmployees()));
                        rows.add(r);
                    }
                    String summary = s.conflicts().isEmpty()
                            ? (rows.isEmpty() ? "No overlapping absences between " + from + " and " + to + "." : rows.size() + " day(s) with overlapping absences but no threshold breaches between " + from + " and " + to + ".")
                            : s.conflicts().size() + " day(s) breach staffing thresholds between " + from + " and " + to + ": "
                            + s.conflicts().stream().limit(6).map(g -> g.date() + " " + g.groupName() + " (" + g.explanation() + ")").collect(Collectors.joining("; ")) + ".";
                    return ToolOutput.of(summary, Map.of("period", period(from, to), "includesPending", pending, "days", rows, "notes", s.notes()),
                            new Evidence("get_staffing_conflicts", "Staffing analysis", null, period(from, to), Map.of("scope", scope.name(), "includesPending", pending),
                                    List.of(new Column("date", "Date"), new Column("group", "Group"), new Column("absent", "Absent"), new Column("headcount", "Headcount"),
                                            new Column("absentPercent", "Absent %"), new Column("threshold", "Threshold"), new Column("breach", "Breach")), rows, null, null),
                            List.of(new Link("Open staffing", "/leave/staffing")));
                });
    }

    @Bean
    public AiTool runReportTool() {
        return tool("run_leave_report", "Run a predefined, permission-checked leave report. Reports: leave.utilization.monthly, leave.department.summary, leave.status.summary, "
                        + "leave.outstanding.approvals, leave.balances, leave.upcoming.absences, leave.period.comparison (current vs previous period; default this quarter vs last).",
                schema(Map.of("report", enumProp("Report id", REPORT_IDS), "from", dateProp("Period start"), "to", dateProp("Period end"),
                        "department", string("Department name or code"), "leaveType", string("Leave type code"), "year", integerProp("Leave year (balances report)"),
                        "scope", enumProp("TEAM or ORG", List.of("TEAM", "ORG"))), "report"),
                AiFeature.REPORTS, List.of(Permissions.LEAVE_REPORT_TEAM, Permissions.LEAVE_REPORT_ORG),
                (ctx, in) -> {
                    CurrentUser u = ctx.user();
                    String id = oneOf(in, "report", REPORT_IDS).orElseThrow();
                    UUID dept = str(in, "department", 120).map(name -> directory.departments(u.organizationId()).stream()
                            .filter(dd -> dd.name().equalsIgnoreCase(name) || dd.code().equalsIgnoreCase(name)).findFirst()
                            .orElseThrow(() -> new InvalidToolInput("Unknown department " + name)).id()).orElse(null);
                    UUID type = str(in, "leaveType", 40).map(t -> support.type(u, t).getId()).orElse(null);
                    ReportResult r = reports.run(u, id, new ReportParams(date(in, "from").orElse(null), date(in, "to").orElse(null), dept, type, null,
                            integer(in, "year", 2000, 2100).orElse(null), oneOf(in, "scope", List.of("TEAM", "ORG")).orElse(null)));
                    for (Map<String, Object> row : r.rows()) {
                        Object emp = row.get("employee");
                        if (emp instanceof String s) ctx.sensitive(s);
                        Object appr = row.get("approver");
                        if (appr instanceof String s) ctx.sensitive(s);
                    }
                    List<Column> cols = r.columns().stream().map(c -> new Column(c.key(), c.label())).toList();
                    String summary = r.title() + " (" + r.period().values().stream().map(Object::toString).collect(Collectors.joining(" to ")) + "): "
                            + r.rows().size() + " row(s)" + (r.totals().isEmpty() ? "" : "; totals " + r.totals()) + "." + (r.notes().isEmpty() ? "" : " Note: " + String.join(" ", r.notes()));
                    List<Map<String, Object>> modelRows = r.rows().stream().limit(60).toList();
                    String query = "?report=" + id;
                    return ToolOutput.of(summary, Map.of("title", r.title(), "period", r.period(), "filters", r.filters(), "rows", modelRows,
                                    "totals", r.totals(), "notes", r.notes(), "rowCount", r.rows().size()),
                            new Evidence("run_leave_report", r.title(), null, r.period(), r.filters(), cols, r.rows(), r.totals().isEmpty() ? null : r.totals(), null),
                            List.of(new Link("Open in Reports", "/leave/reports" + query)));
                });
    }

    @Bean
    public AiTool openExceptionsTool() {
        return tool("get_open_exceptions", "List open HR leave exceptions (deterministically detected conditions such as pending past SLA, missing documents, unassigned approvers) with reasons and severity.",
                schema(Map.of("severity", enumProp("Optional minimum severity filter", List.of("HIGH", "MEDIUM", "LOW")))),
                AiFeature.EXCEPTION_SUMMARY, List.of(Permissions.LEAVE_EXCEPTION_MANAGE),
                (ctx, in) -> {
                    Optional<LeaveException.Severity> sev = enumOf(in, "severity", LeaveException.Severity.class);
                    List<LeaveException> list = exceptions.list(ctx.user(), List.of(LeaveException.Status.OPEN, LeaveException.Status.ACKNOWLEDGED), null).stream()
                            .filter(e -> sev.map(s -> e.getSeverity().ordinal() >= s.ordinal()).orElse(true)).toList();
                    Map<String, Long> byType = list.stream().collect(Collectors.groupingBy(LeaveException::getType, TreeMap::new, Collectors.counting()));
                    List<Map<String, Object>> rows = list.stream().limit(40).map(e -> Map.<String, Object>of("severity", e.getSeverity().name(), "type", e.getType(),
                            "title", e.getTitle(), "reason", e.getReason(), "status", e.getStatus().name())).toList();
                    directory.byIds(ctx.user().organizationId(), list.stream().map(LeaveException::getEmployeeId).filter(Objects::nonNull).collect(Collectors.toSet()))
                            .values().forEach(e -> support.register(ctx, e));
                    String summary = list.isEmpty() ? "There are no open exceptions." : list.size() + " open exception(s): "
                            + byType.entrySet().stream().map(e -> e.getValue() + " " + e.getKey().toLowerCase().replace('_', ' ')).collect(Collectors.joining(", ")) + ".";
                    return ToolOutput.of(summary, Map.of("countsByType", byType, "exceptions", rows),
                            new Evidence("get_open_exceptions", "Open exceptions", null, Map.of("asOf", ctx.today().toString()), Map.of(),
                                    List.of(new Column("severity", "Severity"), new Column("type", "Type"), new Column("title", "Title"), new Column("status", "Status")), rows, null, null),
                            List.of(new Link("Open exception queue", "/hr/exceptions")));
                });
    }

    // ------------------------------------------------------------------ proposals (human-confirmed actions)

    @Bean
    public AiTool proposeHolidayTool() {
        return tool("propose_holiday", "Prepare a new public holiday entry. It is NOT created until an authorized person confirms it in the UI.",
                schema(Map.of("date", dateProp("Holiday date"), "name", string("Holiday name")), "date", "name"),
                AiFeature.ACTIONS, List.of(Permissions.LEAVE_CONFIG_MANAGE),
                (ctx, in) -> proposal(ctx, LeaveActionHandlers.CREATE_HOLIDAY, Map.of("date", date(in, "date").orElseThrow().toString(),
                        "name", requiredStr(in, "name", 150))));
    }

    @Bean
    public AiTool proposeBalanceAdjustmentTool() {
        return tool("propose_balance_adjustment", "Prepare an administrative leave balance adjustment (positive credit or negative debit, half-day steps) with a reason. NOT applied until confirmed by an authorized person.",
                schema(Map.of("employee", string("Employee name or code"), "leaveType", string("Leave type code"), "year", integerProp("Leave year, default current"),
                        "amount", numberProp("Days to add (positive) or remove (negative)"), "reason", string("Reason recorded in the ledger")), "employee", "leaveType", "amount", "reason"),
                AiFeature.ACTIONS, List.of(Permissions.LEAVE_BALANCE_ADJUST),
                (ctx, in) -> {
                    EmployeeRef e = support.employee(ctx, requiredStr(in, "employee", 120));
                    LeaveType t = support.type(ctx.user(), requiredStr(in, "leaveType", 40));
                    BigDecimal amount = decimal(in, "amount").orElseThrow();
                    return proposal(ctx, LeaveActionHandlers.ADJUST_BALANCE, Map.of("employeeId", e.id().toString(), "leaveTypeId", t.getId().toString(),
                            "year", integer(in, "year", 2000, 2100).orElse(calendars.leaveYear(ctx.user().organizationId()).of(ctx.today())), "amount", amount.toPlainString(),
                            "reason", requiredStr(in, "reason", 500)));
                });
    }

    @Bean
    public AiTool draftNotificationTool() {
        return tool("draft_notification", "Draft an in-app notification to one employee, a department or the whole organization. It is NOT sent until confirmed; large audiences need an extra confirmation.",
                schema(Map.of("audience", enumProp("Who receives it", List.of("EMPLOYEE", "DEPARTMENT", "ORGANIZATION")),
                        "target", string("Employee name/code or department name/code (not needed for ORGANIZATION)"),
                        "title", string("Short title"), "body", string("Message text (plain text)")), "audience", "title", "body"),
                AiFeature.ACTIONS, List.of(Permissions.NOTIFICATION_SEND),
                (ctx, in) -> {
                    String audience = oneOf(in, "audience", List.of("EMPLOYEE", "DEPARTMENT", "ORGANIZATION")).orElseThrow();
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("audience", audience);
                    payload.put("title", requiredStr(in, "title", 150));
                    payload.put("body", requiredStr(in, "body", 2000));
                    if (audience.equals("EMPLOYEE")) payload.put("targetId", support.employee(ctx, requiredStr(in, "target", 120)).id().toString());
                    if (audience.equals("DEPARTMENT")) {
                        String name = requiredStr(in, "target", 120);
                        payload.put("targetId", directory.departments(ctx.user().organizationId()).stream()
                                .filter(dd -> dd.name().equalsIgnoreCase(name) || dd.code().equalsIgnoreCase(name)).findFirst()
                                .orElseThrow(() -> new InvalidToolInput("Unknown department " + name)).id().toString());
                    }
                    return proposal(ctx, LeaveActionHandlers.SEND_NOTIFICATION, payload);
                });
    }

    private ToolOutput proposal(ToolContext ctx, String type, Map<String, Object> payload) {
        CurrentUserProvider.require(ctx.user(), Permissions.AI_ACTION_CONFIRM);
        AiActionProposal p = actions.propose(ctx.user(), type, payload);
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("prepared", p.getTitle());
        model.put("affectedRecords", p.getAffectedCount());
        model.put("status", "awaiting confirmation by the user in the UI");
        return new ToolOutput("Prepared for your review: " + p.getTitle() + ". Nothing has changed yet — confirm it below to apply.",
                model, null, List.of(), p.getId(), null);
    }
}
