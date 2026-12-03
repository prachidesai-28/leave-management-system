package com.hrp.hr.leave;

import com.fasterxml.jackson.databind.JsonNode;
import com.hrp.support.Fixtures;
import com.hrp.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** End-to-end leave workflow against the real API, database and security. "Today" is Monday 2026-10-19. */
class LeaveWorkflowIT extends IntegrationTest {

    @Autowired JdbcTemplate jdbc;
    Fixtures.World w;

    @BeforeEach
    void setUp() {
        w = fixtures.world();
    }

    private JsonNode balance(String who, UUID type) {
        Res r = get(w, who, "/api/v1/leave/balances/me");
        assertThat(r.status()).isEqualTo(200);
        for (JsonNode b : r.body()) if (b.path("leaveTypeId").asText().equals(type.toString())) return b;
        throw new AssertionError("no balance");
    }

    private JsonNode submit(String who, Map<String, Object> body) {
        Res r = post(w, who, "/api/v1/leave/requests", body);
        assertThat(r.status()).as(String.valueOf(r.body())).isEqualTo(201);
        return r.body();
    }

    @Test
    void submitReservesThenApprovalConsumesExactlyOnce() {
        JsonNode req = submit("e1", leave(w.cl, "2026-10-21", "2026-10-21"));
        assertThat(req.path("status").asText()).isEqualTo("PENDING");
        assertThat(req.path("chargeableDays").decimalValue()).isEqualByComparingTo("1");
        JsonNode b = balance("e1", w.cl);
        assertThat(b.path("reserved").decimalValue()).isEqualByComparingTo("1");
        assertThat(b.path("available").decimalValue()).isEqualByComparingTo("11");

        Res approved = post(w, "mgr", "/api/v1/leave/requests/" + req.path("id").asText() + "/approve", versioned(req.path("version").asLong(), "ok"));
        assertThat(approved.status()).isEqualTo(200);
        assertThat(approved.body().path("status").asText()).isEqualTo("APPROVED");
        b = balance("e1", w.cl);
        assertThat(b.path("consumed").decimalValue()).isEqualByComparingTo("1");
        assertThat(b.path("reserved").decimalValue()).isEqualByComparingTo("0");
        assertThat(b.path("available").decimalValue()).isEqualByComparingTo("11");
        List<String> types = jdbc.queryForList("select tx_type from leave_balance_transaction where leave_request_id = ? order by created_at",
                String.class, UUID.fromString(req.path("id").asText()));
        assertThat(types).containsExactly("RESERVATION", "RESERVATION_RELEASE", "CONSUMPTION");
    }

    @Test
    void duplicateSubmissionWithSameIdempotencyKeyCreatesOneRequest() {
        Map<String, String> h = Map.of("Idempotency-Key", "dup-key-1");
        Res a = post(w, "e1", "/api/v1/leave/requests", leave(w.cl, "2026-10-22", "2026-10-22"), h);
        Res b = post(w, "e1", "/api/v1/leave/requests", leave(w.cl, "2026-10-22", "2026-10-22"), h);
        assertThat(a.status()).isEqualTo(201);
        assertThat(b.status()).isEqualTo(201);
        assertThat(b.body().path("id").asText()).isEqualTo(a.body().path("id").asText());
        assertThat(jdbc.queryForObject("select count(*) from leave_request where employee_id = ?", Integer.class, w.emp("e1"))).isEqualTo(1);
        assertThat(balance("e1", w.cl).path("reserved").decimalValue()).isEqualByComparingTo("1");
    }

    @Test
    void overlappingRequestIsRejectedButComplementaryHalfDayIsAllowed() {
        Map<String, Object> morning = leave(w.cl, "2026-10-22", "2026-10-22");
        morning.put("startPortion", "FIRST_HALF");
        morning.put("endPortion", "FIRST_HALF");
        submit("e1", morning);
        Res overlap = post(w, "e1", "/api/v1/leave/requests", leave(w.cl, "2026-10-22", "2026-10-23"));
        assertThat(overlap.status()).isEqualTo(422);
        assertThat(overlap.code()).isEqualTo("POLICY_VALIDATION_FAILED");
        assertThat(overlap.body().path("details").path("checks").toString()).contains("NO_OVERLAP");
        Map<String, Object> afternoon = leave(w.cl, "2026-10-22", "2026-10-22");
        afternoon.put("startPortion", "SECOND_HALF");
        afternoon.put("endPortion", "SECOND_HALF");
        assertThat(post(w, "e1", "/api/v1/leave/requests", afternoon).status()).isEqualTo(201);
    }

    @Test
    void policyChecksRejectInsufficientBalanceNoticeAndInvalidDates() {
        // EL: 15 accrued by October; 2 Nov - 24 Nov is 16 working days (Diwali excluded)
        Res tooMuch = post(w, "e1", "/api/v1/leave/requests", leave(w.el, "2026-11-02", "2026-11-24"));
        assertThat(tooMuch.status()).isEqualTo(422);
        assertThat(tooMuch.body().path("details").path("checks").toString()).contains("SUFFICIENT_BALANCE");
        // EL needs 7 days notice
        Res notice = post(w, "e1", "/api/v1/leave/requests", leave(w.el, "2026-10-21", "2026-10-21"));
        assertThat(notice.body().path("details").path("checks").toString()).contains("MIN_NOTICE");
        // CL cannot be backdated; end before start is invalid
        assertThat(post(w, "e1", "/api/v1/leave/requests", leave(w.cl, "2026-10-15", "2026-10-15")).status()).isEqualTo(422);
        assertThat(post(w, "e1", "/api/v1/leave/requests", leave(w.cl, "2026-10-23", "2026-10-21")).status()).isEqualTo(422);
        // Only weekend days -> nothing chargeable
        assertThat(post(w, "e1", "/api/v1/leave/requests", leave(w.cl, "2026-10-24", "2026-10-25")).body().path("details").path("checks").toString())
                .contains("CHARGEABLE_DAYS");
    }

    @Test
    void approverRulesAreEnforcedOnTheBackend() {
        JsonNode own = submit("mgr", leave(w.cl, "2026-10-23", "2026-10-23"));
        Res self = post(w, "mgr", "/api/v1/leave/requests/" + own.path("id").asText() + "/approve", versioned(own.path("version").asLong(), null));
        assertThat(self.status()).isEqualTo(403);
        JsonNode e1 = submit("e1", leave(w.cl, "2026-10-23", "2026-10-23"));
        // A manager of another team cannot even see it.
        assertThat(post(w, "opsMgr", "/api/v1/leave/requests/" + e1.path("id").asText() + "/approve", versioned(e1.path("version").asLong(), null)).status()).isEqualTo(404);
        // A peer employee cannot see it either.
        assertThat(get(w, "e2", "/api/v1/leave/requests/" + e1.path("id").asText()).status()).isEqualTo(404);
        // HR can decide anyone's request, including the manager's own.
        assertThat(post(w, "hr", "/api/v1/leave/requests/" + own.path("id").asText() + "/approve", versioned(own.path("version").asLong(), null)).status()).isEqualTo(200);
    }

    @Test
    void staleScreensAndDoubleDecisionsAreRejected() {
        JsonNode r = submit("e1", leave(w.cl, "2026-10-21", "2026-10-21"));
        String id = r.path("id").asText();
        assertThat(post(w, "mgr", "/api/v1/leave/requests/" + id + "/approve", versioned(r.path("version").asLong() + 7, null)).code()).isEqualTo("STALE_DATA");
        assertThat(post(w, "mgr", "/api/v1/leave/requests/" + id + "/approve", versioned(r.path("version").asLong(), null)).status()).isEqualTo(200);
        Res again = post(w, "hr", "/api/v1/leave/requests/" + id + "/reject", versioned(r.path("version").asLong(), "late"));
        assertThat(again.status()).isEqualTo(409);
        assertThat(again.code()).isEqualTo("ALREADY_DECIDED");
    }

    @Test
    void rejectionNeedsReasonAndReleasesReservation() {
        JsonNode r = submit("e1", leave(w.cl, "2026-10-21", "2026-10-21"));
        String id = r.path("id").asText();
        assertThat(post(w, "mgr", "/api/v1/leave/requests/" + id + "/reject", versioned(r.path("version").asLong(), " ")).status()).isEqualTo(400);
        assertThat(post(w, "mgr", "/api/v1/leave/requests/" + id + "/reject", versioned(r.path("version").asLong(), "Release crunch")).status()).isEqualTo(200);
        assertThat(balance("e1", w.cl).path("available").decimalValue()).isEqualByComparingTo("12");
    }

    @Test
    void cancellingApprovedLeaveReversesConsumption() {
        JsonNode r = submit("e1", leave(w.cl, "2026-10-27", "2026-10-28"));
        JsonNode a = post(w, "mgr", "/api/v1/leave/requests/" + r.path("id").asText() + "/approve", versioned(r.path("version").asLong(), null)).body();
        assertThat(balance("e1", w.cl).path("available").decimalValue()).isEqualByComparingTo("10");
        Res c = post(w, "e1", "/api/v1/leave/requests/" + a.path("id").asText() + "/cancel", versioned(a.path("version").asLong(), "Plans changed"));
        assertThat(c.status()).isEqualTo(200);
        assertThat(c.body().path("status").asText()).isEqualTo("CANCELLED");
        JsonNode b = balance("e1", w.cl);
        assertThat(b.path("consumed").decimalValue()).isEqualByComparingTo("0");
        assertThat(b.path("available").decimalValue()).isEqualByComparingTo("12");
    }

    @Test
    void concurrentApprovalsProduceExactlyOneDecisionAndOneDeduction() throws Exception {
        JsonNode r = submit("e1", leave(w.cl, "2026-10-29", "2026-10-29"));
        String id = r.path("id").asText();
        long v = r.path("version").asLong();
        String mgrToken = token(w, "mgr");
        String hrToken = token(w, "hr");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        Callable<Integer> byMgr = () -> { start.await(); return call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/leave/requests/" + id + "/approve"), mgrToken, versioned(v, null), Map.of()).status(); };
        Callable<Integer> byHr = () -> { start.await(); return call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/leave/requests/" + id + "/approve"), hrToken, versioned(v, null), Map.of()).status(); };
        Future<Integer> f1 = pool.submit(byMgr);
        Future<Integer> f2 = pool.submit(byHr);
        start.countDown();
        List<Integer> statuses = List.of(f1.get(30, TimeUnit.SECONDS), f2.get(30, TimeUnit.SECONDS));
        pool.shutdown();
        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        assertThat(jdbc.queryForObject("select count(*) from leave_balance_transaction where leave_request_id = ? and tx_type = 'CONSUMPTION'",
                Integer.class, UUID.fromString(id))).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from approval_decision where leave_request_id = ? and to_status = 'APPROVED'",
                Integer.class, UUID.fromString(id))).isEqualTo(1);
    }

    @Test
    void concurrentSubmissionsCannotOverdrawTheBalance() throws Exception {
        // Leave e2 with 3 CL days, then fire 6 parallel single-day requests.
        Map<String, Object> adj = new HashMap<>(Map.of("employeeId", w.emp("e2").toString(), "leaveTypeId", w.cl.toString(), "year", 2026,
                "amount", -9, "reason", "Test setup"));
        assertThat(post(w, "hr", "/api/v1/leave/balances/adjustments", adj).status()).isEqualTo(200);
        String token = token(w, "e2");
        List<String> dates = List.of("2026-10-20", "2026-10-21", "2026-10-22", "2026-10-23", "2026-10-26", "2026-10-27");
        ExecutorService pool = Executors.newFixedThreadPool(6);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (String d : dates) {
            futures.add(pool.submit(() -> { start.await(); return call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/leave/requests"), token, leave(w.cl, d, d), Map.of()).status(); }));
        }
        start.countDown();
        int created = 0;
        for (Future<Integer> f : futures) if (f.get(60, TimeUnit.SECONDS) == 201) created++;
        pool.shutdown();
        assertThat(created).isEqualTo(3);
        JsonNode b = balance("e2", w.cl);
        assertThat(b.path("available").decimalValue()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(get(w, "hr", "/api/v1/leave/balances/reconciliation?year=2026").body().size()).isZero();
    }

    @Test
    void requiredDocumentBlocksApprovalUntilAttached() throws Exception {
        // SL is backdatable and needs a document beyond 2 days: Tue 13 - Thu 15 Oct = 3 days.
        JsonNode r = submit("e1", leave(w.sl, "2026-10-13", "2026-10-15"));
        String id = r.path("id").asText();
        Res blocked = post(w, "mgr", "/api/v1/leave/requests/" + id + "/approve", versioned(r.path("version").asLong(), null));
        assertThat(blocked.status()).isEqualTo(422);
        assertThat(blocked.body().path("details").path("checks").toString()).contains("DOCUMENT_REQUIRED");
        // A file that claims to be a PDF but is not is rejected (magic-byte check).
        Res fake = call(multipart("/api/v1/leave/requests/" + id + "/documents").file(new MockMultipartFile("file", "x.pdf", "application/pdf", "<script>".getBytes())),
                token(w, "e1"), null, Map.of());
        assertThat(fake.status()).isEqualTo(415);
        Res up = call(multipart("/api/v1/leave/requests/" + id + "/documents").file(new MockMultipartFile("file", "cert.pdf", "application/pdf", "%PDF-1.4 test".getBytes())),
                token(w, "e1"), null, Map.of());
        assertThat(up.status()).isEqualTo(201);
        // The department's HR and Super Admins can open the medical document; HR of another department cannot.
        String docId = up.body().path("id").asText();
        assertThat(get(w, "mgr", "/api/v1/leave/requests/" + id + "/documents/" + docId).status()).isEqualTo(200);
        assertThat(get(w, "hr", "/api/v1/leave/requests/" + id + "/documents/" + docId).status()).isEqualTo(200);
        assertThat(get(w, "opsMgr", "/api/v1/leave/requests/" + id + "/documents/" + docId).status()).isIn(403, 404);
        assertThat(get(w, "opsMgr", "/api/v1/leave/requests/" + id).status()).isEqualTo(404);
        assertThat(post(w, "mgr", "/api/v1/leave/requests/" + id + "/approve", versioned(r.path("version").asLong(), null)).status()).isEqualTo(200);
    }

    private static Map<String, Object> combined(String start, String end, Object... typeAndDays) {
        List<Map<String, Object>> parts = new ArrayList<>();
        for (int i = 0; i < typeAndDays.length; i += 2) parts.add(Map.of("leaveTypeId", typeAndDays[i].toString(), "days", typeAndDays[i + 1]));
        Map<String, Object> body = new HashMap<>();
        body.put("startDate", start);
        body.put("endDate", end);
        body.put("reason", "Family trip");
        if (parts.size() > 0) body.put("parts", parts);
        return body;
    }

    @Test
    void combinedLeaveSpreadsOneAbsenceOverSeveralTypesAllOrNothing() {
        // Mon 16 - Wed 25 Nov 2026 = 8 working days.
        // Suggestion: an even share per non-medical type, extra days from leave that lapses (ML has the largest balance).
        JsonNode plan = post(w, "e1", "/api/v1/leave/requests/combined/preview", combined("2026-11-16", "2026-11-25")).body();
        assertThat(plan.path("workingDays").asInt()).isEqualTo(8);
        assertThat(plan.path("suggested").asBoolean()).isTrue();
        assertThat(plan.path("valid").asBoolean()).as(plan.toString()).isTrue();
        List<String> split = new ArrayList<>();
        plan.path("parts").forEach(p -> split.add(p.path("code").asText() + "=" + p.path("days").asInt()));
        assertThat(split).containsExactly("CL=2", "EL=2", "ML=4");

        // A part that breaks its own rule (CL allows at most 3 days in a row) fails the whole request.
        Res bad = post(w, "e1", "/api/v1/leave/requests/combined", combined("2026-11-16", "2026-11-25", w.cl, 4, w.el, 4));
        assertThat(bad.status()).isEqualTo(422);
        assertThat(bad.body().path("message").asText()).startsWith("Part 1 (CL");
        assertThat(post(w, "e1", "/api/v1/leave/requests/combined", combined("2026-11-16", "2026-11-25", w.cl, 2, w.el, 2)).code())
                .isEqualTo("COMBINED_DAYS_MISMATCH");
        assertThat(post(w, "e1", "/api/v1/leave/requests/combined", combined("2026-11-16", "2026-11-25", w.cl, 4, w.cl, 4)).code())
                .isEqualTo("COMBINED_DUPLICATE_TYPE");

        // Nothing from the failed attempt was kept, so the same dates go through now.
        Res ok = post(w, "e1", "/api/v1/leave/requests/combined", combined("2026-11-16", "2026-11-25", w.cl, 2, w.el, 2, w.ml, 4));
        assertThat(ok.status()).as(String.valueOf(ok.body())).isEqualTo(201);
        assertThat(ok.body()).hasSize(3);
        assertThat(ok.body().findValuesAsText("startDate")).containsExactly("2026-11-16", "2026-11-18", "2026-11-20");
        assertThat(ok.body().findValuesAsText("endDate")).containsExactly("2026-11-17", "2026-11-19", "2026-11-25");
        assertThat(ok.body().findValuesAsText("status")).containsOnly("PENDING");
        assertThat(ok.body().findValuesAsText("combinedGroupId")).hasSize(3).doesNotContainNull().containsOnly(ok.body().get(0).path("combinedGroupId").asText());
        // Each part is an ordinary request: the department HR sees all three and approves them one by one.
        String pending = get(w, "mgr", "/api/v1/leave/approvals/pending").body().toString();
        ok.body().forEach(r -> assertThat(pending).contains(r.path("id").asText()));
        JsonNode mlPart = ok.body().get(2);
        assertThat(post(w, "mgr", "/api/v1/leave/requests/" + mlPart.path("id").asText() + "/approve", versioned(mlPart.path("version").asLong(), null)).status()).isEqualTo(200);
    }

    @Autowired com.hrp.hr.leave.service.LeaveConfigService config;

    @Test
    void unpaidLeaveFillsTheShortfallAndGenderLimitsEligibility() {
        // e1 is male: Maternity Leave is not offered. EL is switched off, so only CL (max 3 in a row) is paid.
        jdbc.update("update employee_profile set gender = 'MALE' where id = ?", w.emp("e1"));
        jdbc.update("update leave_type set active = false where id = ?", w.el);
        jdbc.update("update leave_type set eligible_gender = 'FEMALE' where id = ?", w.ml);
        var hr = w.user("hr");
        var lwp = config.createType(hr, new com.hrp.hr.leave.service.LeaveConfigService.LeaveTypeInput("LWP", "Leave Without Pay", null,
                "#64748b", true, false, true, false, "ANY", true));
        config.createPolicyVersion(hr, lwp.getId(), java.time.LocalDate.of(2023, 1, 1), new com.hrp.hr.leave.domain.LeavePolicy.Rules(
                BigDecimal.ZERO, com.hrp.hr.leave.domain.AccrualMethod.UPFRONT, false, BigDecimal.ZERO, null, true, true,
                new BigDecimal("30"), 0, null, true, false, true, null));

        String balances = get(w, "e1", "/api/v1/leave/balances/me").body().toString();
        assertThat(balances).doesNotContain(w.ml.toString()).contains(lwp.getId().toString());

        // Mon 16 - Fri 20 Nov 2026 = 5 working days: 3 CL + 2 LWP.
        JsonNode plan = post(w, "e1", "/api/v1/leave/requests/combined/preview", combined("2026-11-16", "2026-11-20")).body();
        List<String> split = new ArrayList<>();
        plan.path("parts").forEach(p -> split.add(p.path("code").asText() + "=" + p.path("days").asInt() + (p.path("paid").asBoolean() ? "" : "u")));
        assertThat(split).as(plan.toString()).containsExactly("CL=3", "LWP=2u");
        assertThat(plan.path("valid").asBoolean()).as(plan.toString()).isTrue();
        assertThat(plan.path("unpaidDays").asInt()).isEqualTo(2);
        assertThat(plan.path("notes").toString()).contains("then 2 day(s) of Leave Without Pay");
        // Next year's dates use next year's entitlement, so paid leave still comes first.
        JsonNode nextYear = post(w, "e1", "/api/v1/leave/requests/combined/preview", combined("2027-01-11", "2027-01-15")).body();
        assertThat(nextYear.path("unpaidDays").asInt()).as(nextYear.toString()).isEqualTo(2);

        Res ok = post(w, "e1", "/api/v1/leave/requests/combined", combined("2026-11-16", "2026-11-20", w.cl, 3, lwp.getId(), 2));
        assertThat(ok.status()).as(String.valueOf(ok.body())).isEqualTo(201);
        assertThat(ok.body().findValuesAsText("endDate")).containsExactly("2026-11-18", "2026-11-20");
        JsonNode unpaid = balance("e1", lwp.getId());
        assertThat(unpaid.path("paid").asBoolean()).isFalse();
        assertThat(unpaid.path("reserved").decimalValue()).isEqualByComparingTo("2");

        // Maternity Leave is refused for a male employee.
        assertThat(post(w, "e1", "/api/v1/leave/requests", leave(w.ml, "2026-12-01", "2026-12-01")).status()).isEqualTo(422);
    }

    @Test
    void hrLeaveIsApprovedOnlyBySuperAdmin() {
        JsonNode r = submit("mgr", leave(w.cl, "2026-10-21", "2026-10-21"));
        String id = r.path("id").asText();
        long v = r.path("version").asLong();
        // A second Engineering HR can see the request but cannot decide it.
        Res appointed = post(w, "admin", "/api/v1/hr-appointments", Map.of("employeeId", w.emp("e2").toString(), "departmentId", w.engDept.toString()));
        assertThat(appointed.status()).as(String.valueOf(appointed.body())).isEqualTo(201);
        String e2Token = freshToken(w.email("e2"), Fixtures.PASSWORD);
        Res byPeerHr = call(MockMvcRequestBuilders.post("/api/v1/leave/requests/" + id + "/approve"), e2Token, versioned(v, null), Map.of());
        assertThat(byPeerHr.status()).isEqualTo(403);
        assertThat(byPeerHr.body().path("message").asText()).contains("Super Admin");
        Res peerInbox = call(MockMvcRequestBuilders.get("/api/v1/leave/approvals/pending"), e2Token, null, Map.of());
        assertThat(peerInbox.body().toString()).doesNotContain(id);
        // HR of another department cannot even see it; the Super Admin approves it.
        assertThat(post(w, "opsMgr", "/api/v1/leave/requests/" + id + "/approve", versioned(v, null)).status()).isEqualTo(404);
        assertThat(get(w, "admin", "/api/v1/leave/approvals/pending").body().toString()).contains(id);
        assertThat(post(w, "admin", "/api/v1/leave/requests/" + id + "/approve", versioned(v, null)).status()).isEqualTo(200);
    }

    @Test
    void superAdminAppointsHrWithANewLogin() {
        Map<String, Object> newHire = new HashMap<>();
        newHire.put("employeeCode", "NEW-" + w.orgId.toString().substring(0, 6));
        newHire.put("firstName", "Nia");
        newHire.put("lastName", "New");
        newHire.put("email", "nia-" + w.orgId.toString().substring(0, 8) + "@test.local");
        newHire.put("departmentId", w.opsDept.toString());
        newHire.put("joinDate", "2025-01-01");
        Res created = post(w, "admin", "/api/v1/employees", newHire);
        assertThat(created.status()).as(String.valueOf(created.body())).isEqualTo(201);
        String empId = created.body().path("employee").path("id").asText();
        // Department HR cannot appoint HR; a login needs a password.
        assertThat(post(w, "mgr", "/api/v1/hr-appointments", Map.of("employeeId", empId, "departmentId", w.engDept.toString())).status()).isEqualTo(403);
        assertThat(post(w, "admin", "/api/v1/hr-appointments", Map.of("employeeId", empId, "departmentId", w.engDept.toString())).code()).isEqualTo("PASSWORD_REQUIRED");
        String loginId = "nia.hr-" + w.orgId.toString().substring(0, 8) + "@test.local";
        Res ok = post(w, "admin", "/api/v1/hr-appointments",
                Map.of("employeeId", empId, "departmentId", w.engDept.toString(), "loginEmail", loginId, "password", "Appointed@12345"));
        assertThat(ok.status()).as(String.valueOf(ok.body())).isEqualTo(201);
        assertThat(ok.body().path("departmentName").asText()).isEqualTo("Engineering");
        // The new HR signs in and sees Engineering only.
        String t = freshToken(loginId, "Appointed@12345");
        JsonNode pendingFromE1 = submit("e1", leave(w.cl, "2026-10-22", "2026-10-22"));
        assertThat(call(MockMvcRequestBuilders.get("/api/v1/leave/approvals/pending"), t, null, Map.of()).body().toString())
                .contains(pendingFromE1.path("id").asText());
        assertThat(call(MockMvcRequestBuilders.get("/api/v1/leave/balances/" + w.emp("ops1")), t, null, Map.of()).status()).isEqualTo(404);
        assertThat(get(w, "admin", "/api/v1/hr-appointments").body().toString()).contains(loginId);
        // Removing the appointment takes HR access away.
        String userId = ok.body().path("userId").asText();
        assertThat(call(MockMvcRequestBuilders.delete("/api/v1/hr-appointments/" + userId), token(w, "admin"), null, Map.of()).status()).isEqualTo(204);
        String after = freshToken(loginId, "Appointed@12345");
        assertThat(call(MockMvcRequestBuilders.get("/api/v1/leave/approvals/pending"), after, null, Map.of()).body().toString())
                .doesNotContain(pendingFromE1.path("id").asText());
    }

    @Test
    void departmentTransferRoutesPendingApprovalsToTheNewDepartmentsHr() {
        JsonNode r = submit("e2", leave(w.cl, "2026-10-21", "2026-10-21"));
        JsonNode emp = get(w, "hr", "/api/v1/employees/" + w.emp("e2")).body();
        JsonNode e = emp.path("employee");
        Map<String, Object> update = new HashMap<>();
        update.put("employeeCode", e.path("employeeCode").asText());
        update.put("firstName", "Eva");
        update.put("lastName", "Two");
        update.put("email", e.path("email").asText());
        update.put("departmentId", w.opsDept.toString());
        update.put("joinDate", e.path("joinDate").asText());
        update.put("version", emp.path("version").asLong());
        assertThat(put(w, "hr", "/api/v1/employees/" + w.emp("e2"), update).status()).isEqualTo(200);
        assertThat(get(w, "opsMgr", "/api/v1/leave/approvals/pending").body().toString()).contains(r.path("id").asText());
        assertThat(get(w, "mgr", "/api/v1/leave/approvals/pending").body().toString()).doesNotContain(r.path("id").asText());
        assertThat(post(w, "mgr", "/api/v1/leave/requests/" + r.path("id").asText() + "/approve", versioned(r.path("version").asLong(), null)).status()).isIn(403, 404);
        assertThat(post(w, "opsMgr", "/api/v1/leave/requests/" + r.path("id").asText() + "/approve", versioned(r.path("version").asLong(), null)).status()).isEqualTo(200);
    }

    @Test
    void newPolicyVersionAppliesFromItsEffectiveDate() {
        Map<String, Object> rules = new HashMap<>(Map.of("effectiveFrom", "2026-11-01", "annualAllocation", 18, "accrualMethod", "MONTHLY", "prorateOnJoin", true,
                "carryForwardMax", 15, "reservePending", true, "minNoticeDays", 30, "allowCancelAfterApproval", true));
        assertThat(post(w, "hr", "/api/v1/leave/config/types/" + w.el + "/policies", rules).status()).isEqualTo(201);
        // October dates still use v1 (7 days notice): 28 Oct is 9 days away -> fine.
        assertThat(post(w, "e1", "/api/v1/leave/requests", leave(w.el, "2026-10-28", "2026-10-28")).status()).isEqualTo(201);
        // November dates use v2 (30 days notice): 16 Nov is 28 days away -> rejected.
        Res r = post(w, "e1", "/api/v1/leave/requests", leave(w.el, "2026-11-16", "2026-11-16"));
        assertThat(r.status()).isEqualTo(422);
        assertThat(r.body().path("details").path("checks").toString()).contains("MIN_NOTICE");
    }

    @Test
    void yearBoundaryRequestChargesEachYear() {
        // HR approves an EL crossing into 2027: 28-31 Dec (4 days) + 4-5 Jan (2 days), Jan 1 is not a configured holiday here.
        Res r = post(w, "e1", "/api/v1/leave/requests", leave(w.el, "2026-12-28", "2027-01-01"));
        assertThat(r.status()).as(String.valueOf(r.body())).isEqualTo(201);
        assertThat(r.body().path("chargeBreakdown").path("2026").decimalValue()).isEqualByComparingTo("4");
        assertThat(r.body().path("chargeBreakdown").path("2027").decimalValue()).isEqualByComparingTo("1");
    }
}
