package com.hrp.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.HashMap;
import java.util.Map;

import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Base for full-stack tests: real Spring context, real PostgreSQL (embedded), real security filters. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestClockConfig.class)
public abstract class IntegrationTest {

    @Autowired protected MockMvc mvc;
    @Autowired protected ObjectMapper mapper;
    @Autowired protected Fixtures fixtures;

    private final Map<String, String> tokens = new HashMap<>();

    public record Res(int status, JsonNode body) {
        public String code() { return body == null ? null : body.path("code").asText(null); }
    }

    protected String token(Fixtures.World w, String key) {
        return tokens.computeIfAbsent(w.orgId + ":" + key, k -> {
            try {
                MvcResult r = mvc.perform(MockMvcRequestBuilders.post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("email", w.email(key), "password", Fixtures.PASSWORD)))).andReturn();
                if (r.getResponse().getStatus() != 200) throw new IllegalStateException("Login failed for " + key + ": " + r.getResponse().getContentAsString());
                return mapper.readTree(r.getResponse().getContentAsString()).path("accessToken").asText();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    /** Logs in without the token cache (for accounts whose roles change during a test). */
    protected String freshToken(String email, String password) {
        try {
            MvcResult r = mvc.perform(MockMvcRequestBuilders.post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.writeValueAsString(Map.of("email", email, "password", password)))).andReturn();
            if (r.getResponse().getStatus() != 200) throw new IllegalStateException("Login failed for " + email + ": " + r.getResponse().getContentAsString());
            return mapper.readTree(r.getResponse().getContentAsString()).path("accessToken").asText();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    protected Res call(MockHttpServletRequestBuilder req, String token, Object body, Map<String, String> headers) {
        try {
            if (token != null) req.header("Authorization", "Bearer " + token);
            headers.forEach(req::header);
            if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
            MvcResult r = mvc.perform(req).andReturn();
            String text = r.getResponse().getContentAsString();
            JsonNode node = null;
            if (!text.isBlank()) {
                try { node = mapper.readTree(text); } catch (com.fasterxml.jackson.core.JsonProcessingException e) { node = null; }
            }
            return new Res(r.getResponse().getStatus(), node);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    protected Res get(Fixtures.World w, String who, String path) { return call(MockMvcRequestBuilders.get(path), token(w, who), null, Map.of()); }
    protected Res post(Fixtures.World w, String who, String path, Object body) { return call(MockMvcRequestBuilders.post(path), token(w, who), body, Map.of()); }
    protected Res post(Fixtures.World w, String who, String path, Object body, Map<String, String> headers) { return call(MockMvcRequestBuilders.post(path), token(w, who), body, headers); }
    protected Res put(Fixtures.World w, String who, String path, Object body) { return call(MockMvcRequestBuilders.put(path), token(w, who), body, Map.of()); }

    protected static Map<String, Object> leave(Object typeId, String start, String end) {
        Map<String, Object> m = new HashMap<>();
        m.put("leaveTypeId", typeId.toString());
        m.put("startDate", start);
        m.put("endDate", end);
        return m;
    }

    protected static Map<String, Object> versioned(long version, String comment) {
        Map<String, Object> m = new HashMap<>();
        m.put("version", version);
        m.put("comment", comment);
        return m;
    }
}
