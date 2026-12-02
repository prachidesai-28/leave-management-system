package com.hrp.platform.notifications;

import java.util.List;

/** Extension point: modules register the notification templates they send. */
public interface NotificationTemplateProvider {
    List<NotificationTemplate> templates();
}
