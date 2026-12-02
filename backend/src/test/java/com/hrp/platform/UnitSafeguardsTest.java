package com.hrp.platform;

import com.hrp.hr.leave.service.BalanceLedgerServiceAccess;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.integrations.SecretCipher;
import com.hrp.platform.integrations.UrlSafetyValidator;
import com.hrp.platform.integrations.WebhookSignatures;
import com.hrp.platform.modules.SemVer;
import com.hrp.platform.reporting.CsvWriter;
import com.hrp.platform.reporting.ReportResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

/** Fast unit tests for security- and correctness-critical helpers. */
class UnitSafeguardsTest {

    @Test
    void semverRanges() {
        assertThat(SemVer.parse("1.4.2").satisfies(">=1.0.0 <2.0.0")).isTrue();
        assertThat(SemVer.parse("2.0.0").satisfies(">=1.0.0 <2.0.0")).isFalse();
        assertThat(SemVer.parse("0.9.9").satisfies(">=1.0.0")).isFalse();
        assertThatThrownBy(() -> SemVer.parse("1.0")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void ssrfValidatorRejectsUnsafeDestinations() {
        UrlSafetyValidator v = new UrlSafetyValidator(List.of("example.com", "*.example.com", "localhost", "169.254.169.254"), false);
        assertThatThrownBy(() -> v.validate("http://example.com")).isInstanceOf(ApiException.class).hasMessageContaining("https");
        assertThatThrownBy(() -> v.validate("https://evil.test/x")).hasMessageContaining("approved destination");
        assertThatThrownBy(() -> v.validate("https://user:pw@example.com")).hasMessageContaining("Credentials");
        assertThatThrownBy(() -> v.validate("https://example.com:8443")).hasMessageContaining("port");
        assertThatThrownBy(() -> v.validate("https://localhost")).hasMessageContaining("private");
        assertThatThrownBy(() -> v.validate("https://169.254.169.254/latest/meta-data")).hasMessageContaining("private");
        assertThatThrownBy(() -> v.validate("https://evilexample.com")).hasMessageContaining("approved destination");
    }

    @Test
    void webhookSignaturesVerifyAndRejectTamperingOrReplay() {
        long now = Instant.parse("2026-10-19T00:00:00Z").getEpochSecond();
        String body = "{\"type\":\"ping\"}";
        String sig = WebhookSignatures.sign("s3cret", now, body);
        assertThat(WebhookSignatures.verify("s3cret", sig, body, now)).isTrue();
        assertThat(WebhookSignatures.verify("s3cret", sig, body + " ", now)).isFalse();
        assertThat(WebhookSignatures.verify("other", sig, body, now)).isFalse();
        assertThat(WebhookSignatures.verify("s3cret", sig, body, now + 3600)).isFalse();
        assertThat(WebhookSignatures.verify("s3cret", null, body, now)).isFalse();
    }

    @Test
    void secretCipherRoundTripsAndDetectsTampering() {
        SecretCipher c = new SecretCipher("dGVzdC1vbmx5LW1hc3Rlci1rZXktMzJieXRlcy0hISE=");
        String enc = c.encrypt("sk-test-123");
        assertThat(enc).doesNotContain("sk-test");
        assertThat(c.decrypt(enc)).isEqualTo("sk-test-123");
        assertThat(c.encrypt("sk-test-123")).isNotEqualTo(enc); // random IV
        char[] chars = enc.toCharArray();
        chars[10] = chars[10] == 'A' ? 'B' : 'A';
        assertThatThrownBy(() -> c.decrypt(new String(chars))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void csvExportNeutralizesFormulaInjection() {
        ReportResult r = new ReportResult("x", "T", Map.of("from", "2026-01-01"), Map.of(), List.of(ReportResult.Column.text("a", "A")),
                List.of(Map.of("a", "=HYPERLINK(\"http://x\")"), Map.of("a", "plain, with comma")), Map.of(), null, List.of(), Instant.now());
        String csv = CsvWriter.write(r);
        assertThat(csv).contains("\"'=HYPERLINK(\"\"http://x\"\")\"").contains("\"plain, with comma\"");
    }

    @Test
    void prorationAndRounding() {
        assertThat(BalanceLedgerServiceAccess.monthsEmployedFromJoin(LocalDate.of(2026, 1, 1))).isEqualTo(12);
        assertThat(BalanceLedgerServiceAccess.monthsEmployedFromJoin(LocalDate.of(2026, 7, 15))).isEqualTo(6);
        assertThat(BalanceLedgerServiceAccess.monthsEmployedFromJoin(LocalDate.of(2026, 7, 16))).isEqualTo(5);
        assertThat(BalanceLedgerServiceAccess.roundToHalf(new BigDecimal("4.74"))).isEqualByComparingTo("4.5");
        assertThat(BalanceLedgerServiceAccess.roundToHalf(new BigDecimal("4.75"))).isEqualByComparingTo("5");
    }
}
