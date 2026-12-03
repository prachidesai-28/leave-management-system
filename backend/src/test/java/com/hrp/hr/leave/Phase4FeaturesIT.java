package com.hrp.hr.leave;

import com.fasterxml.jackson.databind.JsonNode;
import com.hrp.support.Fixtures;
import com.hrp.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Encashment, WFH / on-duty, CSV imports, payroll export and the iCal feed. "Today" is Monday 2026-10-19. */
class Phase4FeaturesIT extends IntegrationTest {

    @Autowired JdbcTemplate jdbc;
    Fixtures.World w;

    @BeforeEach
    void setUp() {
        w = fixtures.world();
    }

    private BigDecimal available(String who, String code) {
        for (JsonNode b : get(w, who, "/api/v1/leave/balances/me").body()) {
            if (b.path("leaveTypeCode").asText().equals(code)) return b.path("available").decimalValue();
        }
        return null;
    }

    private String code(String key) {
        return jdbc.queryForObject("select employee_code from employee_profile where id = ?", String.class, w.emp(key));
    }

    private static Map<String, Object> work(String kind, String start, String end, String place) {
        Map<String, Object> m = new HashMap<>();
        m.put("kind", kind);
        m.put("startDate", start);
        m.put("endDate", end);
        m.put("place", place);
        m.put("reason", "Release work");
        return m;
    }

    @Test
    void encashmentWithinRulesDebitsBalanceAndReachesPayroll() {
        assertThat(get(w, "e1", "/api/v1/leave/encashment/options").body()).isEmpty();
        assertThat(post(w, "e1", "/api/v1/leave/encashment", Map.of("leaveTypeId", w.el.toString(), "days", 1)).status()).isEqualTo(422);

        Map<String, Object> rule = new HashMap<>();
        rule.put("encashable", true);
        rule.put("maxDaysPerYear", 5);
        rule.put("minBalance", 2);
        assertThat(put(w, "e1", "/api/v1/leave/encashment/rules/" + w.el, rule).status()).isEqualTo(403);
        Res r = put(w, "hr", "/api/v1/leave/encashment/rules/" + w.el, rule);
        assertThat(r.status()).as(String.valueOf(r.body())).isEqualTo(200);

        JsonNode opt = get(w, "e1", "/api/v1/leave/encashment/options").body().get(0);
        assertThat(opt.path("code").asText()).isEqualTo("EL");
        assertThat(opt.path("maxNow").decimalValue()).isEqualByComparingTo("5");
        BigDecimal before = available("e1", "EL");

        assertThat(post(w, "e1", "/api/v1/leave/encashment", Map.of("leaveTypeId", w.el.toString(), "days", 6)).code()).isEqualTo("OVER_LIMIT");
        Res req = post(w, "e1", "/api/v1/leave/encashment", Map.of("leaveTypeId", w.el.toString(), "days", 3, "reason", "Year end"));
        assertThat(req.status()).as(String.valueOf(req.body())).isEqualTo(201);
        // The pending request counts against the yearly limit.
        assertThat(get(w, "e1", "/api/v1/leave/encashment/options").body().get(0).path("maxNow").decimalValue()).isEqualByComparingTo("2");

        String id = req.body().path("id").asText();
        Map<String, Object> decision = versioned(req.body().path("version").asLong(), null);
        assertThat(post(w, "e2", "/api/v1/leave/encashment/" + id + "/approve", decision).status()).isEqualTo(403);
        assertThat(get(w, "mgr", "/api/v1/leave/encashment/pending").body().toString()).contains(id);
        Res ok = post(w, "mgr", "/api/v1/leave/encashment/" + id + "/approve", decision);
        assertThat(ok.status()).as(String.valueOf(ok.body())).isEqualTo(200);
        assertThat(ok.body().path("status").asText()).isEqualTo("APPROVED");
        assertThat(available("e1", "EL")).isEqualByComparingTo(before.subtract(new BigDecimal("3")));

        Res payroll = get(w, "hr", "/api/v1/reports/leave.payroll?from=2026-10-01&to=2026-10-31");
        assertThat(payroll.status()).as(String.valueOf(payroll.body())).isEqualTo(200);
        JsonNode row = null;
        for (JsonNode x : payroll.body().path("rows")) if (x.path("employeeCode").asText().equals(code("e1"))) row = x;
        assertThat(row).isNotNull();
        assertThat(row.path("encashedDays").decimalValue()).isEqualByComparingTo("3");
        assertThat(row.path("workingDays").asInt()).isEqualTo(22);
        assertThat(get(w, "mgr", "/api/v1/reports/leave.payroll").status()).isEqualTo(403);
    }

    @Test
    void payrollCountsUnpaidLeaveSeparately() {
        jdbc.update("update leave_type set paid = false where id = ?", w.cl);
        Res leave = post(w, "e2", "/api/v1/leave/requests", leave(w.cl, "2026-10-27", "2026-10-28"));
        assertThat(leave.status()).as(String.valueOf(leave.body())).isEqualTo(201);
        Res ok = post(w, "mgr", "/api/v1/leave/requests/" + leave.body().path("id").asText() + "/approve", versioned(leave.body().path("version").asLong(), null));
        assertThat(ok.status()).as(String.valueOf(ok.body())).isEqualTo(200);
        JsonNode row = null;
        for (JsonNode x : get(w, "hr", "/api/v1/reports/leave.payroll?from=2026-10-01&to=2026-10-31").body().path("rows")) {
            if (x.path("employeeCode").asText().equals(code("e2"))) row = x;
        }
        assertThat(row).isNotNull();
        assertThat(row.path("unpaidLeave").decimalValue()).isEqualByComparingTo("2");
        assertThat(row.path("payableDays").decimalValue()).isEqualByComparingTo("20");
    }

    @Test
    void workFromHomeAndOnDuty() {
        Res wfh = post(w, "e1", "/api/v1/leave/work", work("WFH", "2026-10-21", "2026-10-23", null));
        assertThat(wfh.status()).as(String.valueOf(wfh.body())).isEqualTo(201);
        assertThat(wfh.body().path("days").decimalValue()).isEqualByComparingTo("3");
        assertThat(post(w, "e1", "/api/v1/leave/work", work("WFH", "2026-10-23", "2026-10-23", null)).status()).isEqualTo(409);
        assertThat(post(w, "e1", "/api/v1/leave/work", work("ON_DUTY", "2026-11-02", "2026-11-02", null)).code()).isEqualTo("PLACE_REQUIRED");
        assertThat(post(w, "e1", "/api/v1/leave/work", work("WFH", "2026-10-24", "2026-10-25", null)).code()).isEqualTo("NO_WORKING_DAYS");

        assertThat(post(w, "e1", "/api/v1/leave/requests", leave(w.cl, "2026-10-26", "2026-10-26")).status()).isEqualTo(201);
        assertThat(post(w, "e1", "/api/v1/leave/work", work("WFH", "2026-10-26", "2026-10-26", null)).code()).isEqualTo("ON_LEAVE");

        assertThat(put(w, "hr", "/api/v1/leave/work/policy", Map.of("wfhDaysPerMonth", 4)).status()).isEqualTo(200);
        assertThat(post(w, "e1", "/api/v1/leave/work", work("WFH", "2026-10-28", "2026-10-29", null)).code()).isEqualTo("WFH_LIMIT");
        Res fourth = post(w, "e1", "/api/v1/leave/work", work("WFH", "2026-10-28", "2026-10-28", null));
        assertThat(fourth.status()).as(String.valueOf(fourth.body())).isEqualTo(201);
        assertThat(get(w, "e1", "/api/v1/leave/work/policy").body().path("wfhUsedThisMonth").decimalValue()).isEqualByComparingTo("4");

        Res od = post(w, "e1", "/api/v1/leave/work", work("ON_DUTY", "2026-11-02", "2026-11-03", "Client site, Pune"));
        assertThat(od.status()).as(String.valueOf(od.body())).isEqualTo(201);

        String id = wfh.body().path("id").asText();
        Map<String, Object> decision = versioned(wfh.body().path("version").asLong(), null);
        assertThat(post(w, "e2", "/api/v1/leave/work/" + id + "/approve", decision).status()).isEqualTo(403);
        assertThat(get(w, "mgr", "/api/v1/leave/work/pending").body().size()).isEqualTo(3);
        Res ok = post(w, "mgr", "/api/v1/leave/work/" + id + "/approve", decision);
        assertThat(ok.status()).as(String.valueOf(ok.body())).isEqualTo(200);
        assertThat(get(w, "mgr", "/api/v1/leave/work/team?from=2026-10-01&to=2026-10-31").body().toString()).contains(id);

        Res cancelled = post(w, "e1", "/api/v1/leave/work/" + id + "/cancel", versioned(ok.body().path("version").asLong(), null));
        assertThat(cancelled.status()).as(String.valueOf(cancelled.body())).isEqualTo(200);
        assertThat(cancelled.body().path("status").asText()).isEqualTo("CANCELLED");
    }

    @Test
    void employeeImportIsAllOrNothing() {
        String mgrCode = code("mgr");
        String csv = "employee_code,first_name,last_name,email,join_date,department_code,manager_code,location\r\n"
                + "N1,Nina,New,nina@import.test,2026-10-01,ENG," + mgrCode + ",Pune\r\n"
                + "N2,\"Noor, Jr\",New,noor@import.test,2026-10-05,eng,N1,\r\n";
        Integer before = jdbc.queryForObject("select count(*) from employee_profile where organization_id = ?", Integer.class, w.orgId);

        assertThat(post(w, "e1", "/api/v1/employees/import", Map.of("csv", csv, "dryRun", true)).status()).isEqualTo(403);
        Res dry = post(w, "hr", "/api/v1/employees/import", Map.of("csv", csv, "dryRun", true));
        assertThat(dry.status()).as(String.valueOf(dry.body())).isEqualTo(200);
        assertThat(dry.body().path("errors")).isEmpty();
        assertThat(dry.body().path("saved").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from employee_profile where organization_id = ?", Integer.class, w.orgId)).isEqualTo(before);

        String bad = csv + "N3,Ned,New,ned@import.test,05/10/2026,XYZ,,\r\n";
        Res failed = post(w, "hr", "/api/v1/employees/import", Map.of("csv", bad, "dryRun", false));
        assertThat(failed.body().path("saved").asBoolean()).isFalse();
        assertThat(failed.body().path("errors").size()).isEqualTo(2);
        assertThat(failed.body().path("errors").get(0).path("line").asInt()).isEqualTo(4);
        assertThat(jdbc.queryForObject("select count(*) from employee_profile where organization_id = ?", Integer.class, w.orgId)).isEqualTo(before);

        Res real = post(w, "hr", "/api/v1/employees/import", Map.of("csv", csv, "dryRun", false));
        assertThat(real.body().path("created").asInt()).as(String.valueOf(real.body())).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                select m.employee_code from employee_profile e join employee_profile m on m.id = e.manager_id
                where e.organization_id = ? and e.employee_code = 'N2'""", String.class, w.orgId)).isEqualTo("N1");
        assertThat(jdbc.queryForObject("select first_name from employee_profile where organization_id = ? and employee_code = 'N2'",
                String.class, w.orgId)).isEqualTo("Noor, Jr");
        assertThat(post(w, "hr", "/api/v1/employees/import", Map.of("csv", csv, "dryRun", false)).body().path("errors").size()).isEqualTo(2);
    }

    @Test
    void openingBalanceImportIsIdempotent() {
        BigDecimal before = available("e1", "CL");
        String csv = "employee_code,leave_type_code,days,reason\n" + code("e1") + ",cl,2.5,Carried from old system\n";
        Res first = post(w, "hr", "/api/v1/leave/balances/import", Map.of("csv", csv, "dryRun", false));
        assertThat(first.status()).as(String.valueOf(first.body())).isEqualTo(200);
        assertThat(first.body().path("posted").asInt()).isEqualTo(1);
        assertThat(available("e1", "CL")).isEqualByComparingTo(before.add(new BigDecimal("2.5")));

        Res again = post(w, "hr", "/api/v1/leave/balances/import", Map.of("csv", csv, "dryRun", false));
        assertThat(again.body().path("posted").asInt()).isZero();
        assertThat(again.body().path("alreadyImported").asInt()).isEqualTo(1);
        assertThat(available("e1", "CL")).isEqualByComparingTo(before.add(new BigDecimal("2.5")));

        Res bad = post(w, "hr", "/api/v1/leave/balances/import", Map.of("csv", "employee_code,leave_type_code,days\nNOPE,CL,x\n", "dryRun", true));
        assertThat(bad.body().path("errors").size()).isEqualTo(2);
    }

    @Test
    void privateCalendarFeed() throws Exception {
        assertThat(post(w, "e1", "/api/v1/leave/requests", leave(w.cl, "2026-10-27", "2026-10-27")).status()).isEqualTo(201);
        Res created = post(w, "e1", "/api/v1/leave/ical", null);
        assertThat(created.status()).as(String.valueOf(created.body())).isEqualTo(200);
        String path = created.body().path("path").asText();

        MvcResult feed = mvc.perform(MockMvcRequestBuilders.get(path)).andReturn();
        assertThat(feed.getResponse().getStatus()).isEqualTo(200);
        assertThat(feed.getResponse().getContentType()).startsWith("text/calendar");
        String ics = feed.getResponse().getContentAsString();
        assertThat(ics).startsWith("BEGIN:VCALENDAR\r\n").contains("SUMMARY:Holiday: Diwali", "DTSTART;VALUE=DATE:20261027",
                "SUMMARY:Casual Leave - pending", "END:VCALENDAR");
        assertThat(get(w, "e1", "/api/v1/leave/ical").body().path("enabled").asBoolean()).isTrue();

        // The manager sees approved team leave without the leave type.
        Res mgrFeed = post(w, "mgr", "/api/v1/leave/ical", null);
        String mgrIcs = mvc.perform(MockMvcRequestBuilders.get(mgrFeed.body().path("path").asText())).andReturn().getResponse().getContentAsString();
        assertThat(mgrIcs).doesNotContain("Eli One");

        // Rotating the link turns the old one off; so does revoking.
        String newPath = post(w, "e1", "/api/v1/leave/ical", null).body().path("path").asText();
        assertThat(mvc.perform(MockMvcRequestBuilders.get(path)).andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(MockMvcRequestBuilders.get(newPath)).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(call(MockMvcRequestBuilders.delete("/api/v1/leave/ical"), token(w, "e1"), null, Map.of()).status()).isEqualTo(204);
        assertThat(mvc.perform(MockMvcRequestBuilders.get(newPath)).andReturn().getResponse().getStatus()).isEqualTo(404);
    }
}
