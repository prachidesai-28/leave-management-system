package com.hrp.hr.leave;

import com.fasterxml.jackson.databind.JsonNode;
import com.hrp.support.Fixtures;
import com.hrp.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Multi-level approvals and out-of-office delegation. "Today" is Monday 2026-10-19. */
class ApprovalChainIT extends IntegrationTest {

    @Autowired JdbcTemplate jdbc;
    Fixtures.World w;

    @BeforeEach
    void setUp() {
        w = fixtures.world();
        // e1 reports to e2 (a plain employee with a login); mgr is the Engineering HR.
        jdbc.update("update employee_profile set manager_id = ? where id = ?", w.emp("e2"), w.emp("e1"));
        Map<String, Object> chain = Map.of("steps", List.of(
                Map.of("approver", "REPORTING_MANAGER"),
                Map.of("approver", "DEPARTMENT_HR"),
                Map.of("approver", "SUPER_ADMIN", "minDays", 3)));
        Res r = put(w, "admin", "/api/v1/leave/config/approval-chain", chain);
        assertThat(r.status()).as(String.valueOf(r.body())).isEqualTo(200);
    }

    private JsonNode submit(String start, String end) {
        Res r = post(w, "e1", "/api/v1/leave/requests", leave(w.el, start, end));
        assertThat(r.status()).as(String.valueOf(r.body())).isEqualTo(201);
        return r.body();
    }

    private Res approve(String who, JsonNode req) {
        JsonNode fresh = get(w, "e1", "/api/v1/leave/requests/" + req.path("id").asText()).body().path("request");
        return post(w, who, "/api/v1/leave/requests/" + req.path("id").asText() + "/approve", versioned(fresh.path("version").asLong(), "ok"));
    }

    @Test
    void requestPassesManagerThenHr() {
        JsonNode req = submit("2026-10-27", "2026-10-27");
        assertThat(req.path("approvalSteps").findValuesAsText("approver")).containsExactly("REPORTING_MANAGER", "DEPARTMENT_HR");
        assertThat(req.path("approvalStep").asInt()).isEqualTo(1);

        // HR must wait for the manager.
        Res early = approve("mgr", req);
        assertThat(early.status()).isEqualTo(403);
        assertThat(early.body().path("message").asText()).contains("Reporting manager");

        // The manager is a plain employee but sees and decides the request.
        assertThat(get(w, "e2", "/api/v1/leave/approvals/me").body().path("pending").asInt()).isEqualTo(1);
        assertThat(get(w, "e2", "/api/v1/leave/requests/" + req.path("id").asText()).status()).isEqualTo(200);
        Res step1 = approve("e2", req);
        assertThat(step1.status()).as(String.valueOf(step1.body())).isEqualTo(200);
        assertThat(step1.body().path("status").asText()).isEqualTo("PENDING");
        assertThat(step1.body().path("approvalStep").asInt()).isEqualTo(2);
        assertThat(get(w, "e2", "/api/v1/leave/approvals/pending").body()).isEmpty();
        // Nothing is consumed until the last step.
        assertThat(jdbc.queryForObject("select count(*) from leave_balance_transaction where leave_request_id = ?::uuid and tx_type = 'CONSUMPTION'",
                Integer.class, req.path("id").asText())).isZero();

        Res step2 = approve("mgr", req);
        assertThat(step2.status()).as(String.valueOf(step2.body())).isEqualTo(200);
        assertThat(step2.body().path("status").asText()).isEqualTo("APPROVED");
        // The employee heard about the first step and the final decision.
        assertThat(jdbc.queryForList("select template_key from notification where recipient_user_id = ? order by created_at", String.class,
                w.userIds.get("e1"))).contains("leave.request.step_approved", "leave.request.approved");
    }

    @Test
    void longRequestsAlsoNeedSuperAdminAndRejectionEndsTheChain() {
        JsonNode req = submit("2026-11-02", "2026-11-04");
        assertThat(req.path("approvalSteps").findValuesAsText("approver")).containsExactly("REPORTING_MANAGER", "DEPARTMENT_HR", "SUPER_ADMIN");
        assertThat(approve("e2", req).status()).isEqualTo(200);
        assertThat(approve("mgr", req).body().path("status").asText()).isEqualTo("PENDING");
        JsonNode fresh = get(w, "e1", "/api/v1/leave/requests/" + req.path("id").asText()).body().path("request");
        Res rejected = post(w, "admin", "/api/v1/leave/requests/" + req.path("id").asText() + "/reject", versioned(fresh.path("version").asLong(), "Project deadline"));
        assertThat(rejected.body().path("status").asText()).isEqualTo("REJECTED");
    }

    @Test
    void delegateApprovesWhileTheApproverIsAway() {
        // The manager delegates to ops1 for this week.
        String candidates = get(w, "e2", "/api/v1/leave/approvals/delegate-candidates").body().toString();
        assertThat(candidates).contains(w.userIds.get("ops1").toString());
        Res d = post(w, "e2", "/api/v1/leave/approvals/delegations",
                Map.of("delegateUserId", w.userIds.get("ops1").toString(), "startDate", "2026-10-19", "endDate", "2026-10-23"));
        assertThat(d.status()).as(String.valueOf(d.body())).isEqualTo(201);
        assertThat(post(w, "e2", "/api/v1/leave/approvals/delegations",
                Map.of("delegateUserId", w.userIds.get("e1").toString(), "startDate", "2026-10-20", "endDate", "2026-10-21")).status()).isEqualTo(409);

        JsonNode req = submit("2026-10-28", "2026-10-28");
        JsonNode status = get(w, "ops1", "/api/v1/leave/approvals/me").body();
        assertThat(status.path("approver").asBoolean()).isTrue();
        assertThat(status.path("pending").asInt()).isEqualTo(1);
        assertThat(approve("ops1", req).body().path("approvalStep").asInt()).isEqualTo(2);

        // After revoking, the delegate no longer decides.
        call(MockMvcRequestBuilders.delete("/api/v1/leave/approvals/delegations/" + d.body().path("id").asText()), token(w, "e2"), null, Map.of());
        JsonNode req2 = submit("2026-10-29", "2026-10-29");
        assertThat(approve("ops1", req2).status()).isIn(403, 404);
    }

    @Test
    void chainValidationRejectsBadConfigurations() {
        assertThat(put(w, "admin", "/api/v1/leave/config/approval-chain", Map.of("steps", List.of(
                Map.of("approver", "DEPARTMENT_HR"), Map.of("approver", "DEPARTMENT_HR")))).status()).isEqualTo(400);
        assertThat(put(w, "admin", "/api/v1/leave/config/approval-chain", Map.of("steps", List.of(
                Map.of("approver", "SUPER_ADMIN", "minDays", 5)))).status()).isEqualTo(400);
        assertThat(put(w, "e1", "/api/v1/leave/config/approval-chain", Map.of("steps", List.of(
                Map.of("approver", "DEPARTMENT_HR")))).status()).isEqualTo(403);
    }
}
