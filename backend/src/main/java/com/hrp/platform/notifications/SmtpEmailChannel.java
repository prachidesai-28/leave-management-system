package com.hrp.platform.notifications;

import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * Sends notification emails through an SMTP server (Gmail, Outlook 365, SendGrid, Amazon SES, Mailgun...).
 * Enabled when {@code hrp.mail.host} (SMTP_HOST) is set. Deliveries are queued and retried by
 * {@link NotificationService}, so a mail outage never blocks or rolls back leave actions.
 */
@Component
public class SmtpEmailChannel implements NotificationChannel {

    private final JavaMailSenderImpl sender;
    private final String from;
    private final String fromName;
    private final String publicUrl;
    private final boolean enabled;

    public SmtpEmailChannel(@Value("${hrp.mail.host:}") String host,
                            @Value("${hrp.mail.port:587}") int port,
                            @Value("${hrp.mail.username:}") String username,
                            @Value("${hrp.mail.password:}") String password,
                            @Value("${hrp.mail.starttls:true}") boolean starttls,
                            @Value("${hrp.mail.ssl:false}") boolean ssl,
                            @Value("${hrp.mail.from:}") String from,
                            @Value("${hrp.mail.from-name:Leave Management}") String fromName,
                            @Value("${hrp.mail.public-url:http://localhost:5173}") String publicUrl) {
        this.enabled = host != null && !host.isBlank();
        this.from = from == null || from.isBlank() ? username : from;
        this.fromName = fromName;
        this.publicUrl = publicUrl.endsWith("/") ? publicUrl.substring(0, publicUrl.length() - 1) : publicUrl;
        this.sender = new JavaMailSenderImpl();
        if (enabled) {
            sender.setHost(host.trim());
            sender.setPort(port);
            if (username != null && !username.isBlank()) {
                sender.setUsername(username);
                sender.setPassword(password);
            }
            sender.setDefaultEncoding(StandardCharsets.UTF_8.name());
            Properties p = sender.getJavaMailProperties();
            p.put("mail.smtp.auth", String.valueOf(username != null && !username.isBlank()));
            p.put("mail.smtp.starttls.enable", String.valueOf(starttls));
            p.put("mail.smtp.ssl.enable", String.valueOf(ssl));
            p.put("mail.smtp.connectiontimeout", "10000");
            p.put("mail.smtp.timeout", "15000");
            p.put("mail.smtp.writetimeout", "15000");
        }
    }

    @Override
    public String name() { return "email"; }

    @Override
    public boolean enabled() { return enabled; }

    public String sender() { return from; }

    @Override
    public void deliver(Message message) throws Exception {
        if (!enabled) throw new IllegalStateException("SMTP is not configured (set SMTP_HOST)");
        if (message.recipientEmail() == null || message.recipientEmail().isBlank()) throw new IllegalArgumentException("Recipient has no email address");
        if (from == null || from.isBlank()) throw new IllegalStateException("No sender address (set MAIL_FROM)");
        MimeMessage mime = sender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(mime, true, StandardCharsets.UTF_8.name());
        helper.setFrom(new InternetAddress(from, fromName, StandardCharsets.UTF_8.name()));
        helper.setTo(message.recipientEmail());
        helper.setSubject(message.title());
        String link = message.link() == null ? null : publicUrl + (message.link().startsWith("/") ? "" : "/") + message.link();
        helper.setText(plain(message, link), html(message, link));
        sender.send(mime);
    }

    static String plain(Message m, String link) {
        return m.body() + (link == null ? "" : "\n\nOpen: " + link) + "\n\n-- \nSent by the Leave Management System. Manage notifications in the app.";
    }

    static String html(Message m, String link) {
        String title = HtmlUtils.htmlEscape(m.title());
        String body = HtmlUtils.htmlEscape(m.body()).replace("\n", "<br>");
        String button = link == null ? "" : """
                <p style="margin:24px 0 0"><a href="%s" style="display:inline-block;background:#4f46e5;color:#ffffff;text-decoration:none;\
                padding:10px 18px;border-radius:8px;font-weight:600">Open in Leave Management</a></p>""".formatted(HtmlUtils.htmlEscape(link));
        return """
                <!doctype html><html><body style="margin:0;background:#f4f4f7;font-family:-apple-system,Segoe UI,Roboto,Helvetica,Arial,sans-serif;color:#1f2937">
                <table role="presentation" width="100%%" cellpadding="0" cellspacing="0"><tr><td align="center" style="padding:32px 12px">
                <table role="presentation" width="560" cellpadding="0" cellspacing="0" style="max-width:560px;background:#ffffff;border-radius:12px;border:1px solid #e5e7eb">
                <tr><td style="padding:28px 32px">
                <p style="margin:0 0 4px;font-size:12px;color:#6b7280;letter-spacing:.04em;text-transform:uppercase">Leave Management</p>
                <h1 style="margin:0 0 16px;font-size:20px;line-height:1.3">%s</h1>
                <p style="margin:0;font-size:15px;line-height:1.6">%s</p>%s
                </td></tr></table>
                <p style="font-size:12px;color:#9ca3af;margin:16px 0 0">You receive this because of your role in the Leave Management System.</p>
                </td></tr></table></body></html>""".formatted(title, body, button);
    }
}
