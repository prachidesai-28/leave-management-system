package com.hrp.platform.notifications;

/**
 * Out-of-app delivery channel (email, chat, ...). In-app notifications are always stored first,
 * so a channel failure never loses the notification or rolls back the business operation.
 */
public interface NotificationChannel {

    String name();

    /** Whether this channel should receive a copy of notifications. */
    boolean enabled();

    /** Throws on failure; the delivery is retried with backoff and dead-lettered after repeated failures. */
    void deliver(Message message) throws Exception;

    record Message(String recipientEmail, String title, String body, String link) {}
}
