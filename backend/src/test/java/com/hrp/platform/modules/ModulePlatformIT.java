package com.hrp.platform.modules;

import com.hrp.platform.events.EventDispatcher;
import com.hrp.platform.integrations.WebhookSignatures;
import com.hrp.platform.notifications.NotificationChannel;
import com.hrp.platform.notifications.NotificationService;
import com.hrp.support.Fixtures;
import com.hrp.support.IntegrationTest;
import com.hrp.support.TestClockConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Module lifecycle, event delivery, failure isolation and the connector framework. */
@Import(ModulePlatformIT.FailingChannelConfig.class)
class ModulePlatformIT extends IntegrationTest {

    @TestConfiguration
    static class FailingChannelConfig {
        /** A broken email provider: every delivery throws. */
        @Bean
        NotificationChannel failingChannel() {
            return new NotificationChannel() {
                public String name() { return "broken-email"; }
                public boolean enabled() { return true; }
                public void deliver(Message m) throws Exception { throw new java.io.IOException("SMTP connection refused"); }
            };
        }
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired EventDispatcher dispatcher;
    @Autowired NotificationService notifications;
    Fixtures.World w;

    @BeforeEach
    void setUp() {
        w = fixtures.world();
    }

    @Test
    void dependenciesBlockUnsafeDeactivationAndCoreModulesStayOn() {
        Res inUse = post(w, "admin", "/api/v1/platform/modules/hr.employees/deactivate", null);
        assertThat(inUse.status()).isEqualTo(409);
        assertThat(inUse.code()).isEqualTo("MODULE_IN_USE");
        assertThat(inUse.body().path("details").path("dependents").toString()).contains("hr.leave");
        assertThat(post(w, "admin", "/api/v1/platform/modules/platform.identity/deactivate", null).code()).isEqualTo("MODULE_IS_CORE");
        assertThat(post(w, "admin", "/api/v1/platform/modules/hr.payroll/activate", null).code()).isEqualTo("MODULE_NOT_INSTALLED");
        assertThat(post(w, "mgr", "/api/v1/platform/modules/hr.leave/deactivate", null).status()).isEqualTo(403);
    }

    @Test
    void deactivatingAModuleHidesItsApiButKeepsData() {
        Res req = post(w, "e1", "/api/v1/leave/requests", leave(w.cl, "2026-10-21", "2026-10-21"));
        assertThat(req.status()).isEqualTo(201);
        try {
            assertThat(post(w, "admin", "/api/v1/platform/modules/hr.leave/deactivate", null).status()).isEqualTo(200);
            Res hidden = get(w, "e1", "/api/v1/leave/dashboard");
            assertThat(hidden.status()).isEqualTo(404);
            assertThat(hidden.code()).isEqualTo("MODULE_DISABLED");
            assertThat(get(w, "e1", "/api/v1/platform/navigation").body().toString()).doesNotContain("/leave/requests");
            assertThat(jdbc.queryForObject("select count(*) from leave_request where id = ?", Integer.class, UUID.fromString(req.body().path("id").asText()))).isEqualTo(1);
        } finally {
            assertThat(post(w, "admin", "/api/v1/platform/modules/hr.leave/activate", null).status()).isEqualTo(200);
        }
        assertThat(get(w, "e1", "/api/v1/leave/requests/" + req.body().path("id").asText()).status()).isEqualTo(200);
    }

    @Test
    void exampleModuleConsumesLeaveEventsIdempotently() {
        assertThat(post(w, "admin", "/api/v1/platform/modules/examples.attendance/activate", null).status()).isEqualTo(200);
        try {
            Res req = post(w, "e1", "/api/v1/leave/requests", leave(w.cl, "2026-10-21", "2026-10-22"));
            String id = req.body().path("id").asText();
            assertThat(post(w, "mgr", "/api/v1/leave/requests/" + id + "/approve", versioned(req.body().path("version").asLong(), null)).status()).isEqualTo(200);
            dispatcher.dispatchNow();
            String count = "select count(*) from attendance_authorized_absence where leave_request_id = ?";
            assertThat(jdbc.queryForObject(count, Integer.class, UUID.fromString(id))).isEqualTo(2);
            // Force a redelivery of the same event: the consumer must not duplicate rows.
            UUID delivery = jdbc.queryForObject("""
                    select d.id from event_delivery d join event_outbox e on e.id = d.event_id
                    where e.aggregate_id = ? and e.event_type = 'leave.request.approved' and d.consumer_id like 'examples.attendance%'""", UUID.class, id);
            jdbc.update("update event_delivery set status = 'FAILED' where id = ?", delivery);
            assertThat(dispatcher.retry(delivery)).isTrue();
            dispatcher.dispatchNow();
            assertThat(jdbc.queryForObject(count, Integer.class, UUID.fromString(id))).isEqualTo(2);
            // The event payload carries no reason or comment.
            String payload = jdbc.queryForObject("select payload::text from event_outbox where aggregate_id = ? and event_type = 'leave.request.approved'", String.class, id);
            assertThat(payload).doesNotContain("reason").contains("absenceDays");
        } finally {
            post(w, "admin", "/api/v1/platform/modules/examples.attendance/deactivate", null);
        }
    }

    @Test
    void failedNotificationDeliveryNeverBlocksTheWorkflow() {
        Res req = post(w, "e1", "/api/v1/leave/requests", leave(w.cl, "2026-10-23", "2026-10-23"));
        Res approved = post(w, "mgr", "/api/v1/leave/requests/" + req.body().path("id").asText() + "/approve", versioned(req.body().path("version").asLong(), null));
        assertThat(approved.status()).isEqualTo(200);
        notifications.deliverPending();
        Integer failed = jdbc.queryForObject("""
                select count(*) from notification_delivery d join notification n on n.id = d.notification_id
                where n.organization_id = ? and d.channel = 'broken-email' and d.status = 'FAILED' and d.last_error like '%SMTP%'""", Integer.class, w.orgId);
        assertThat(failed).isGreaterThanOrEqualTo(2);
        // The in-app notification still exists.
        assertThat(get(w, "e1", "/api/v1/notifications/unread-count").body().path("count").asInt()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void connectorsRejectUnsafeDestinationsAndVerifyWebhookSignatures() throws Exception {
        Res ssrf = post(w, "admin", "/api/v1/integrations", Map.of("connectorType", "outbound-webhook", "name", "meta", "baseUrl", "https://169.254.169.254/latest", "enabled", true));
        assertThat(ssrf.status()).isEqualTo(422);
        assertThat(ssrf.code()).isEqualTo("UNSAFE_DESTINATION");
        assertThat(post(w, "admin", "/api/v1/integrations", Map.of("connectorType", "outbound-webhook", "name", "plain", "baseUrl", "http://example.com", "enabled", true)).status()).isEqualTo(422);
        Res created = post(w, "admin", "/api/v1/integrations", Map.of("connectorType", "inbound-webhook", "name", "hook", "enabled", true, "credential", "whsec_test_123"));
        assertThat(created.status()).isEqualTo(201);
        assertThat(created.body().toString()).doesNotContain("whsec_test_123");
        String path = created.body().path("webhookPath").asText();
        String body = "{\"type\":\"attendance.ping\"}";
        long now = TestClockConfig.NOW.getEpochSecond();
        int good = mvc.perform(MockMvcRequestBuilders.post(path).contentType(MediaType.APPLICATION_JSON).content(body)
                .header(WebhookSignatures.HEADER, WebhookSignatures.sign("whsec_test_123", now, body))).andReturn().getResponse().getStatus();
        int forged = mvc.perform(MockMvcRequestBuilders.post(path).contentType(MediaType.APPLICATION_JSON).content(body)
                .header(WebhookSignatures.HEADER, WebhookSignatures.sign("wrong", now, body))).andReturn().getResponse().getStatus();
        assertThat(good).isEqualTo(202);
        assertThat(forged).isEqualTo(401);
    }
}
