package com.hrp.platform.security;

import com.hrp.support.Fixtures;
import com.hrp.support.IntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AuthAndIsolationIT extends IntegrationTest {

    Fixtures.World w;

    @BeforeEach
    void setUp() {
        w = fixtures.world();
    }

    private MockHttpServletResponse login(String email, String password) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("email", email, "password", password)))).andReturn().getResponse();
    }

    private MockHttpServletResponse refresh(String cookie, boolean withHeader) throws Exception {
        var req = MockMvcRequestBuilders.post("/api/v1/auth/refresh");
        if (cookie != null) req.cookie(new Cookie(AuthController.REFRESH_COOKIE, cookie));
        if (withHeader) req.header(AuthController.CSRF_HEADER, "1");
        return mvc.perform(req).andReturn().getResponse();
    }

    @Test
    void loginIssuesShortLivedTokenAndHttpOnlyStrictCookie() throws Exception {
        MockHttpServletResponse res = login(w.email("e1"), Fixtures.PASSWORD);
        assertThat(res.getStatus()).isEqualTo(200);
        String setCookie = res.getHeader("Set-Cookie");
        assertThat(setCookie).contains("HttpOnly").contains("SameSite=Strict").contains("Path=/api/v1/auth");
        assertThat(mapper.readTree(res.getContentAsString()).path("expiresIn").asLong()).isEqualTo(900);
        assertThat(res.getContentAsString()).doesNotContain("passwordHash").doesNotContain(res.getCookie(AuthController.REFRESH_COOKIE).getValue());
    }

    @Test
    void wrongPasswordsLockTheAccount() throws Exception {
        assertThat(login(w.email("e2"), "nope-nope-1").getStatus()).isEqualTo(401);
        assertThat(login("nobody@test.local", "nope-nope-1").getStatus()).isEqualTo(401);
        for (int i = 0; i < 5; i++) login(w.email("e2"), "nope-nope-1");
        MockHttpServletResponse locked = login(w.email("e2"), Fixtures.PASSWORD);
        assertThat(locked.getStatus()).isEqualTo(423);
    }

    @Test
    void refreshRotatesAndReuseRevokesTheWholeSession() throws Exception {
        String first = login(w.email("e1"), Fixtures.PASSWORD).getCookie(AuthController.REFRESH_COOKIE).getValue();
        assertThat(refresh(first, false).getStatus()).isEqualTo(403); // missing anti-CSRF header
        MockHttpServletResponse r1 = refresh(first, true);
        assertThat(r1.getStatus()).isEqualTo(200);
        String second = r1.getCookie(AuthController.REFRESH_COOKIE).getValue();
        assertThat(second).isNotEqualTo(first);
        // Replaying the rotated token is treated as theft: the family is revoked, so the new token dies too.
        assertThat(refresh(first, true).getStatus()).isEqualTo(401);
        assertThat(refresh(second, true).getStatus()).isEqualTo(401);
    }

    @Test
    void protectedEndpointsRequireAValidToken() {
        assertThat(call(MockMvcRequestBuilders.get("/api/v1/leave/dashboard"), null, null, Map.of()).status()).isEqualTo(401);
        assertThat(call(MockMvcRequestBuilders.get("/api/v1/leave/dashboard"), "not.a.jwt", null, Map.of()).status()).isEqualTo(401);
        Res ok = get(w, "e1", "/api/v1/leave/dashboard");
        assertThat(ok.status()).isEqualTo(200);
        assertThat(ok.body().has("hr")).isFalse();
    }

    @Test
    void roleBoundariesAreEnforcedServerSide() {
        assertThat(get(w, "e1", "/api/v1/reports/leave.department.summary").status()).isEqualTo(403);
        assertThat(get(w, "e1", "/api/v1/leave/requests?scope=ORG").status()).isEqualTo(403);
        assertThat(get(w, "e1", "/api/v1/audit").status()).isEqualTo(403);
        assertThat(get(w, "mgr", "/api/v1/leave/exceptions").status()).isEqualTo(403);
        assertThat(post(w, "mgr", "/api/v1/leave/config/holidays", Map.of("date", "2026-12-30", "name", "x")).status()).isEqualTo(403);
        // Department HR only monitors and approves: no platform, AI, audit, policy or balance powers, no org-wide data.
        assertThat(get(w, "mgr", "/api/v1/platform/modules").status()).isEqualTo(403);
        assertThat(get(w, "mgr", "/api/v1/integrations").status()).isEqualTo(403);
        assertThat(get(w, "mgr", "/api/v1/ai/config/models").status()).isEqualTo(403);
        assertThat(get(w, "mgr", "/api/v1/audit").status()).isEqualTo(403);
        assertThat(get(w, "mgr", "/api/v1/hr-appointments").status()).isEqualTo(403);
        assertThat(get(w, "mgr", "/api/v1/leave/requests?scope=ORG").status()).isEqualTo(403);
        assertThat(get(w, "mgr", "/api/v1/leave/requests?scope=TEAM").status()).isEqualTo(200);
        // The Super Admin sees everything.
        assertThat(get(w, "admin", "/api/v1/leave/requests?scope=ORG").status()).isEqualTo(200);
        assertThat(get(w, "admin", "/api/v1/employees").status()).isEqualTo(200);
        assertThat(get(w, "admin", "/api/v1/hr-appointments").status()).isEqualTo(200);
        // Department HR sees its own department only.
        assertThat(get(w, "mgr", "/api/v1/balances/" + w.emp("ops1")).status()).isIn(403, 404);
        assertThat(get(w, "mgr", "/api/v1/leave/balances/" + w.emp("ops1")).status()).isEqualTo(404);
        assertThat(get(w, "mgr", "/api/v1/leave/balances/" + w.emp("e1")).status()).isEqualTo(200);
    }

    @Test
    void organizationsAreIsolated() {
        Fixtures.World other = fixtures.world();
        Res req = post(other, "e1", "/api/v1/leave/requests", leave(other.cl, "2026-10-21", "2026-10-21"));
        String foreignId = req.body().path("id").asText();
        assertThat(get(w, "hr", "/api/v1/leave/requests/" + foreignId).status()).isEqualTo(404);
        assertThat(post(w, "hr", "/api/v1/leave/requests/" + foreignId + "/approve", versioned(req.body().path("version").asLong(), null)).status()).isEqualTo(404);
        assertThat(get(w, "hr", "/api/v1/employees/" + other.emp("e1")).status()).isEqualTo(404);
        assertThat(get(w, "hr", "/api/v1/leave/balances/" + other.emp("e1")).status()).isEqualTo(404);
        // Using another org's leave type id is rejected.
        assertThat(post(w, "e1", "/api/v1/leave/requests", leave(other.cl, "2026-10-22", "2026-10-22")).status()).isEqualTo(400);
        // Org-wide search returns only own org data.
        assertThat(get(w, "hr", "/api/v1/leave/requests?scope=ORG").body().toString()).doesNotContain(foreignId);
    }

    @Test
    void errorsAreConsistentAndLeakNothing() {
        Res bad = post(w, "e1", "/api/v1/leave/requests", Map.of("startDate", "not-a-date"));
        assertThat(bad.status()).isEqualTo(400);
        assertThat(bad.body().path("code").asText()).isNotBlank();
        assertThat(bad.body().path("correlationId").asText()).isNotBlank();
        assertThat(bad.body().toString()).doesNotContain("Exception").doesNotContain("at com.");
    }
}
