package com.hrp.platform.notifications;

import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.GreenMailUtil;
import com.icegreen.greenmail.util.ServerSetupTest;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Sends through a real (in-memory) SMTP server. */
class SmtpEmailChannelTest {

    GreenMail mail;

    @BeforeEach
    void start() {
        mail = new GreenMail(ServerSetupTest.SMTP.dynamicPort());
        mail.start();
    }

    @AfterEach
    void stop() {
        mail.stop();
    }

    private SmtpEmailChannel channel(String host) {
        return new SmtpEmailChannel(host, mail.getSmtp().getPort(), "", "", false, false, "leave@acme.test", "Acme Leave",
                "https://leave.acme.test/");
    }

    @Test
    void sendsHtmlAndTextWithAnAbsoluteLink() throws Exception {
        SmtpEmailChannel c = channel("127.0.0.1");
        assertThat(c.enabled()).isTrue();
        c.deliver(new NotificationChannel.Message("neha@acme.test", "Leave request from <Rahul>",
                "Rahul requested 2 day(s) of Casual Leave.", "/leave/approvals?request=42"));
        MimeMessage[] received = mail.getReceivedMessages();
        assertThat(received).hasSize(1);
        assertThat(received[0].getSubject()).isEqualTo("Leave request from <Rahul>");
        assertThat(received[0].getAllRecipients()[0].toString()).isEqualTo("neha@acme.test");
        assertThat(received[0].getFrom()[0].toString()).contains("leave@acme.test");
        String raw = GreenMailUtil.getWholeMessage(received[0]);
        assertThat(raw).contains("https://leave.acme.test/leave/approvals?request=42");
        // HTML part escapes user-provided text.
        assertThat(raw).contains("&lt;Rahul&gt;");
    }

    @Test
    void disabledWithoutHostAndRefusesMissingRecipient() {
        assertThat(channel("").enabled()).isFalse();
        SmtpEmailChannel c = channel("127.0.0.1");
        assertThatThrownBy(() -> c.deliver(new NotificationChannel.Message(null, "t", "b", null))).isInstanceOf(IllegalArgumentException.class);
    }
}
