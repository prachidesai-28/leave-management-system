package com.hrp.platform.integrations;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Connector types shipped with this release. They demonstrate the framework safely; vendor-specific
 * connectors (payroll, attendance devices, calendars, identity providers) are future work.
 */
@Configuration
public class BuiltInConnectors {

    @Bean
    public ConnectorType outboundWebhookConnector() {
        return new ConnectorType() {
            public String type() { return "outbound-webhook"; }
            public String displayName() { return "Outbound webhook (test connector)"; }
            public String description() {
                return "Sends signed JSON test payloads to an approved HTTPS endpoint. Destination must be on the platform allowlist.";
            }
            public boolean outbound() { return true; }
            public boolean inbound() { return false; }

            public TestResult test(ConnectorContext ctx) {
                if (ctx.baseUrl() == null) return new TestResult(false, "No destination URL configured");
                try {
                    String body = "{\"type\":\"connection.test\",\"sentAt\":\"" + Instant.now() + "\"}";
                    Map<String, String> headers = new java.util.HashMap<>(Map.of("Content-Type", "application/json"));
                    if (ctx.credential() != null) {
                        headers.put(WebhookSignatures.HEADER, WebhookSignatures.sign(ctx.credential(), Instant.now().getEpochSecond(), body));
                    }
                    OutboundHttp.Response res = ctx.http().send("POST", ctx.baseUrl(), body, headers);
                    return res.ok() ? new TestResult(true, "Endpoint responded with HTTP " + res.status())
                            : new TestResult(false, "Endpoint responded with HTTP " + res.status());
                } catch (com.hrp.platform.common.ApiException e) {
                    return new TestResult(false, e.getMessage());
                } catch (java.net.http.HttpTimeoutException e) {
                    return new TestResult(false, "Timed out");
                } catch (Exception e) {
                    return new TestResult(false, "Connection failed: " + e.getClass().getSimpleName());
                }
            }
        };
    }

    @Bean
    public ConnectorType inboundWebhookConnector() {
        return new ConnectorType() {
            public String type() { return "inbound-webhook"; }
            public String displayName() { return "Inbound signed webhook"; }
            public String description() {
                return "Accepts HMAC-SHA256 signed JSON events at /api/v1/integrations/webhooks/{id}. Payloads are logged for review; no business data is changed.";
            }
            public boolean outbound() { return false; }
            public boolean inbound() { return true; }
            public List<String> validateSettings(Map<String, Object> settings) { return List.of(); }

            public TestResult test(ConnectorContext ctx) {
                return ctx.credential() == null
                        ? new TestResult(false, "A signing secret must be configured")
                        : new TestResult(true, "Signing secret configured; endpoint ready to verify requests");
            }
        };
    }
}
