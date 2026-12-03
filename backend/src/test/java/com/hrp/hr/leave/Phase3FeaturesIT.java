package com.hrp.hr.leave;

import com.fasterxml.jackson.databind.JsonNode;
import com.hrp.hr.leave.domain.AccrualMethod;
import com.hrp.hr.leave.domain.LeavePolicy;
import com.hrp.hr.leave.domain.LeaveType;
import com.hrp.hr.leave.service.CompOffService;
import com.hrp.hr.leave.service.LeaveConfigService;
import com.hrp.support.Fixtures;
import com.hrp.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Location holidays, hourly leave, comp-off claims and a non-calendar leave year. "Today" is Monday 2026-10-19. */
class Phase3FeaturesIT extends IntegrationTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired LeaveConfigService config;
    @Autowired CompOffService compOff;
    Fixtures.World w;

    @BeforeEach
    void setUp() {
        w = fixtures.world();
    }

    private JsonNode preview(String who, Map<String, Object> body) {
        Res r = post(w, who, "/api/v1/leave/requests/preview", body);
        assertThat(r.status()).as(String.valueOf(r.body())).isEqualTo(200);
        return r.body();
    }

    private static String check(JsonNode eval, String code) {
        for (JsonNode c : eval.path("checks")) if (c.path("code").asText().equals(code)) return c.path("status").asText();
        return null;
    }

    private BigDecimal balance(String who, String code) {
        for (JsonNode b : get(w, who, "/api/v1/leave/balances/me").body()) {
            if (b.path("leaveTypeCode").asText().equals(code)) return b.path("available").decimalValue();
        }
        return null;
    }

    @Test
    void locationHolidayAppliesOnlyToEmployeesThere() {
        jdbc.update("update employee_profile set work_location = 'Pune' where id = ?", w.emp("e1"));
        Res added = post(w, "admin", "/api/v1/leave/config/holidays", Map.of("date", "2026-10-30", "name", "Pune Fest", "location", "Pune"));
        assertThat(added.status()).as(String.valueOf(added.body())).isBetween(200, 201);
        assertThat(added.body().path("location").asText()).isEqualTo("Pune");
        // Another holiday for every location on the same date conflicts.
        assertThat(post(w, "admin", "/api/v1/leave/config/holidays", Map.of("date", "2026-10-30", "name", "Everyone")).status()).isEqualTo(409);

        assertThat(preview("e1", leave(w.cl, "2026-10-30", "2026-10-30")).path("chargeableDays").decimalValue()).isEqualByComparingTo("0");
        assertThat(preview("e2", leave(w.cl, "2026-10-30", "2026-10-30")).path("chargeableDays").decimalValue()).isEqualByComparingTo("1");
        assertThat(get(w, "admin", "/api/v1/employees/locations").body().toString()).contains("Pune");
    }

    @Test
    void hourlyLeaveIsChargedAsAFractionOfADay() {
        LeaveType shl = config.createType(w.user("hr"), new LeaveConfigService.LeaveTypeInput("SHL", "Short Leave", null, "#a855f7",
                false, false, true, true, "ANY", false, true));
        assertThat(shl.isAllowHourly()).isTrue();
        jdbc.update("update leave_type set allow_hourly = true where id = ?", w.cl);
        Map<String, Object> body = leave(w.cl, "2026-10-27", "2026-10-27");
        body.put("hours", 2);
        Res r = post(w, "e1", "/api/v1/leave/requests", body);
        assertThat(r.status()).as(String.valueOf(r.body())).isEqualTo(201);
        assertThat(r.body().path("chargeableDays").decimalValue()).isEqualByComparingTo("0.25");
        assertThat(r.body().path("hours").decimalValue()).isEqualByComparingTo("2");

        Map<String, Object> notHourly = leave(w.sl, "2026-10-28", "2026-10-28");
        notHourly.put("hours", 2);
        assertThat(check(preview("e1", notHourly), "HOURS_VALID")).isEqualTo("FAIL");
        Map<String, Object> fullDay = leave(w.cl, "2026-10-28", "2026-10-28");
        fullDay.put("hours", 8);
        assertThat(check(preview("e1", fullDay), "HOURS_VALID")).isEqualTo("FAIL");
        // The same day is now taken.
        Map<String, Object> again = leave(w.cl, "2026-10-27", "2026-10-27");
        again.put("hours", 1);
        assertThat(check(preview("e1", again), "NO_OVERLAP")).isEqualTo("FAIL");
    }

    @Test
    void compOffClaimIsApprovedCreditedAndLapses() {
        LeaveType co = config.createType(w.user("hr"), new LeaveConfigService.LeaveTypeInput("CO", "Compensatory Off", null, "#f59e0b", true, false, true));
        config.createPolicyVersion(w.user("hr"), co.getId(), LocalDate.of(2023, 1, 1), new LeavePolicy.Rules(BigDecimal.ZERO, AccrualMethod.UPFRONT, false,
                BigDecimal.ZERO, null, true, false, null, 0, null, true, false, false, null));

        assertThat(post(w, "e1", "/api/v1/leave/comp-off", Map.of("workDate", "2026-10-16", "days", 1, "reason", "Release")).status()).isEqualTo(422);
        Res claim = post(w, "e1", "/api/v1/leave/comp-off", Map.of("workDate", "2026-10-17", "days", 1, "reason", "Weekend release"));
        assertThat(claim.status()).as(String.valueOf(claim.body())).isEqualTo(201);
        assertThat(claim.body().path("dayKind").asText()).isEqualTo("Weekend");
        assertThat(post(w, "e1", "/api/v1/leave/comp-off", Map.of("workDate", "2026-10-17", "days", 1, "reason", "Again")).status()).isEqualTo(409);

        String id = claim.body().path("id").asText();
        Map<String, Object> decision = versioned(claim.body().path("version").asLong(), "Thanks");
        assertThat(post(w, "e2", "/api/v1/leave/comp-off/" + id + "/approve", decision).status()).isEqualTo(403);
        assertThat(get(w, "mgr", "/api/v1/leave/comp-off/pending").body().toString()).contains(id);
        Res approved = post(w, "mgr", "/api/v1/leave/comp-off/" + id + "/approve", decision);
        assertThat(approved.status()).as(String.valueOf(approved.body())).isEqualTo(200);
        assertThat(approved.body().path("status").asText()).isEqualTo("APPROVED");
        assertThat(approved.body().path("expiresOn").asText()).isEqualTo("2027-01-15");
        assertThat(balance("e1", "CO")).isEqualByComparingTo("1");

        jdbc.update("update comp_off_request set expires_on = date '2026-10-18' where id = ?::uuid", id);
        assertThat(compOff.expire(w.orgId)).isEqualTo(1);
        assertThat(balance("e1", "CO")).isEqualByComparingTo("0");
        assertThat(compOff.expire(w.orgId)).isZero();
    }

    @Test
    void aprilToMarchLeaveYear() {
        JsonNode s = get(w, "admin", "/api/v1/leave/config/settings").body();
        Map<String, Object> body = new java.util.HashMap<>(mapper.convertValue(s, Map.class));
        body.put("leaveYearStartMonth", 4);
        Res r = put(w, "admin", "/api/v1/leave/config/settings", body);
        assertThat(r.status()).as(String.valueOf(r.body())).isEqualTo(200);
        assertThat(r.body().path("leaveYearStartMonth").asInt()).isEqualTo(4);

        // Earned Leave accrues 1.5 a month from April: April to October is 7 months.
        JsonNode balances = get(w, "e1", "/api/v1/leave/balances/me").body();
        JsonNode el = null;
        for (JsonNode b : balances) if (b.path("leaveTypeCode").asText().equals("EL")) el = b;
        assertThat(el).isNotNull();
        assertThat(el.path("year").asInt()).isEqualTo(2026);
        assertThat(el.path("entitled").decimalValue()).isEqualByComparingTo("10.5");

        // A request over 31 March / 1 April is charged to two leave years.
        JsonNode eval = preview("e1", leave(w.cl, "2027-03-31", "2027-04-01"));
        assertThat(eval.path("byYear").has("2026")).isTrue();
        assertThat(eval.path("byYear").has("2027")).isTrue();
        assertThat(get(w, "e1", "/api/v1/leave/dashboard").body().path("leaveYearLabel").asText()).isEqualTo("2026-27");
    }
}
