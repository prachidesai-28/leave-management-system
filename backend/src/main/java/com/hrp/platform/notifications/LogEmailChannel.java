package com.hrp.platform.notifications;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Development email channel: writes a redacted delivery line to the log instead of sending mail.
 * A production SMTP/email-provider channel can be added as another {@link NotificationChannel}
 * bean backed by an integration connector. Enabled with {@code hrp.notifications.email-log.enabled}.
 */
@Component
public class LogEmailChannel implements NotificationChannel {

    private static final Logger log = LoggerFactory.getLogger(LogEmailChannel.class);
    private final boolean enabled;

    public LogEmailChannel(@Value("${hrp.notifications.email-log.enabled:true}") boolean enabled,
                           @Value("${hrp.mail.host:}") String smtpHost) {
        // Real email replaces the development log once SMTP is configured.
        this.enabled = enabled && (smtpHost == null || smtpHost.isBlank());
    }

    @Override
    public String name() { return "email-log"; }

    @Override
    public boolean enabled() { return enabled; }

    @Override
    public void deliver(Message message) {
        String to = message.recipientEmail();
        String masked = to == null ? "?" : to.replaceAll("(^.).*(@.*$)", "$1***$2");
        log.info("[email-log] to={} title=\"{}\"", masked, message.title());
    }
}
