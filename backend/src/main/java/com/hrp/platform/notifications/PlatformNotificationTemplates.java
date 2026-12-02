package com.hrp.platform.notifications;

import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class PlatformNotificationTemplates implements NotificationTemplateProvider {
    @Override
    public List<NotificationTemplate> templates() {
        return List.of(
                new NotificationTemplate("platform.custom", "platform.notifications", "{title}", "{body}"),
                new NotificationTemplate("ai.briefing", "platform.ai", "Your {period} HR briefing", "{summary}"));
    }
}
