package com.hrp.platform.notifications;

import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** Email delivery status for administrators, and a test message to check the SMTP settings. */
@RestController
@RequestMapping("/api/v1/notifications/email")
public class EmailSettingsController {

    private final SmtpEmailChannel smtp;
    private final CurrentUserProvider users;
    private final AuditService audit;

    public EmailSettingsController(SmtpEmailChannel smtp, CurrentUserProvider users, AuditService audit) {
        this.smtp = smtp;
        this.users = users;
        this.audit = audit;
    }

    /** No secrets: only whether SMTP is configured and the sender address. */
    public record EmailStatus(boolean configured, String sender) {}

    public record TestResult(boolean sent, String to) {}

    @GetMapping
    public EmailStatus status() {
        users.require(Permissions.INTEGRATION_MANAGE);
        return new EmailStatus(smtp.enabled(), smtp.enabled() ? smtp.sender() : null);
    }

    /** Sends a test email to the signed-in administrator's own address. */
    @PostMapping("/test")
    public TestResult test() {
        CurrentUser user = users.require(Permissions.INTEGRATION_MANAGE);
        if (!smtp.enabled()) {
            throw ApiException.unprocessable("EMAIL_NOT_CONFIGURED", "Email is not configured. Set SMTP_HOST, SMTP_USERNAME, SMTP_PASSWORD and MAIL_FROM on the server.");
        }
        try {
            smtp.deliver(new NotificationChannel.Message(user.email(), "Test email from Leave Management",
                    "Email notifications are working. Leave requests, approvals and reminders will now also arrive by email.", "/"));
        } catch (Exception e) {
            String why = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            throw ApiException.unprocessable("EMAIL_FAILED", "The SMTP server refused the message: " + (why.length() > 300 ? why.substring(0, 300) : why));
        }
        audit.record(user, "notification.email.test_sent", "app_user", user.userId(), Map.of());
        return new TestResult(true, user.email());
    }
}
