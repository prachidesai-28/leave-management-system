package com.hrp.hr.leave.ai;

import com.hrp.platform.ai.AiIntentProvider;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic question matching for the leave module, used when no AI model is available. It maps
 * common phrasings to the same authorized tools the model would call, so answers stay exact.
 */
@Component
public class LeaveIntents implements AiIntentProvider {

    private static final Pattern DATE = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})");
    private static final Map<String, String> TYPES = new LinkedHashMap<>();
    static {
        TYPES.put("maternity", "ML");
        TYPES.put(" ml", "ML");
        TYPES.put("earned", "EL");
        TYPES.put(" el", "EL");
        TYPES.put("casual", "CL");
        TYPES.put(" cl", "CL");
        TYPES.put("sick", "SL");
        TYPES.put("medical", "SL");
        TYPES.put(" sl", "SL");
    }

    private static Optional<String> type(String m) {
        String padded = " " + m + " ";
        return TYPES.entrySet().stream().filter(e -> padded.contains(e.getKey() + " ") || padded.contains(e.getKey())).map(Map.Entry::getValue).findFirst();
    }

    private static Map<String, Object> periodInput(String m, LocalDate today) {
        Map<String, Object> in = new HashMap<>();
        LeaveToolSupport.period(m, today).ifPresent(p -> {
            in.put("from", p[0].toString());
            in.put("to", p[1].toString());
        });
        return in;
    }

    private static Plan plan(int score, String tool, Map<String, Object> input) {
        return new Plan(score, List.of(new PlannedCall(tool, input)));
    }

    @Override
    public List<Plan> match(String m, LocalDate today) {
        List<Plan> plans = new ArrayList<>();
        boolean policyish = m.contains("policy") || m.contains("accrue") || m.contains("carry") || m.contains("rule") || m.contains("document")
                || m.contains("certificate") || m.contains("can i cancel") || m.contains("holidays excluded") || m.contains("holiday count");

        // Balance questions
        if ((m.contains("balance") || m.contains("how much leave") || m.contains("how many days") || m.contains("leave do i have") || m.contains("leave left"))
                && !m.contains("report") && !policyish) {
            plans.add(plan(70, "get_my_leave_balance", Map.of()));
        }

        // Policy questions: structured rules + document retrieval
        if (policyish) {
            List<PlannedCall> calls = new ArrayList<>();
            type(m).ifPresent(t -> calls.add(new PlannedCall("get_leave_policy", Map.of("leaveType", t))));
            calls.add(new PlannedCall("search_policy_documents", Map.of("query", m)));
            plans.add(new Plan(75, calls));
        }

        // "Why is X to Y invalid" / "can I take EL from ... to ..."
        Matcher dm = DATE.matcher(m);
        List<String> dates = new ArrayList<>();
        while (dm.find()) dates.add(dm.group(1));
        if (!dates.isEmpty() && (m.contains("invalid") || m.contains("can i take") || m.contains("can i apply") || m.contains("why") || m.contains("valid"))) {
            Map<String, Object> in = new HashMap<>();
            in.put("leaveType", type(m).orElse("CL"));
            in.put("startDate", dates.get(0));
            in.put("endDate", dates.size() > 1 ? dates.get(1) : dates.get(0));
            plans.add(plan(85, "check_leave_request", in));
        }

        // Pending approvals / attention
        if (m.contains("pending") && (m.contains("approv") || m.contains("how many") || m.contains("request"))) {
            Map<String, Object> in = new HashMap<>();
            Matcher mgr = Pattern.compile("for (?:manager )?([a-z]+(?: [a-z]+)?)(?:'s)? (?:team|approvals)").matcher(m);
            if (mgr.find()) in.put("manager", mgr.group(1));
            plans.add(new Plan(65, List.of(new PlannedCall("get_pending_approvals", in))));
        }
        if (m.contains("attention") || m.contains("today") && m.contains("require")) {
            plans.add(new Plan(60, List.of(new PlannedCall("get_open_exceptions", Map.of()), new PlannedCall("get_pending_approvals", Map.of()))));
        }

        // Overlaps / staffing
        if (m.contains("overlap") || m.contains("staffing") || m.contains("conflict") || m.contains("short-staffed")) {
            plans.add(plan(80, "get_staffing_conflicts", periodInput(m, today)));
        }

        // Upcoming absences
        if (m.contains("upcoming") && (m.contains("absen") || m.contains("leave") || m.contains("off"))) {
            Map<String, Object> in = new HashMap<>(Map.of("report", "leave.upcoming.absences"));
            in.putAll(periodInput(m, today));
            plans.add(plan(72, "run_leave_report", in));
        }

        // Reports
        if (m.contains("report") || m.contains("utilization") || m.contains("compare") || m.contains("trend") || m.contains("highest") || m.contains("department-wise")) {
            String report;
            if (m.contains("compare") && m.contains("quarter")) report = "leave.period.comparison";
            else if (m.contains("department") || m.contains("highest")) report = "leave.department.summary";
            else if (m.contains("rejected") || m.contains("status")) report = "leave.status.summary";
            else if (m.contains("balance")) report = "leave.balances";
            else if (m.contains("outstanding") || m.contains("pending")) report = "leave.outstanding.approvals";
            else report = "leave.utilization.monthly";
            Map<String, Object> in = new HashMap<>(Map.of("report", report));
            if (!report.equals("leave.period.comparison") && !report.equals("leave.balances")) in.putAll(periodInput(m, today));
            plans.add(plan(78, "run_leave_report", in));
        }

        // Exceptions / incomplete information
        if (m.contains("exception") || m.contains("incomplete") || m.contains("missing information") || m.contains("missing document")) {
            plans.add(plan(74, "get_open_exceptions", Map.of()));
        }

        // Generic leave summary
        if ((m.contains("how many") || m.contains("summary") || m.contains("summarize")) && m.contains("leave") && plans.isEmpty()) {
            plans.add(plan(50, "get_leave_summary", periodInput(m, today)));
        }

        // "show my requests"
        if ((m.contains("my requests") || m.contains("my leave requests")) && !m.startsWith("open")) {
            plans.add(plan(55, "search_leave_requests", Map.of("scope", "SELF")));
        }
        return plans;
    }
}
