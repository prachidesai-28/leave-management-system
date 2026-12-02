package com.hrp.platform.security;

/**
 * Permission codes. Each module declares the permissions it owns in its {@code ModuleDescriptor};
 * these constants exist so Java code can reference them without typos.
 */
public final class Permissions {
    private Permissions() {}

    // platform
    public static final String NOTIFICATION_SELF = "notification.self";
    public static final String NOTIFICATION_SEND = "notification.send";
    public static final String AUDIT_READ = "audit.read";
    public static final String MODULE_MANAGE = "module.manage";
    public static final String INTEGRATION_MANAGE = "integration.manage";
    public static final String PLATFORM_HEALTH_READ = "platform.health.read";
    public static final String PLATFORM_USERS_MANAGE = "platform.users.manage";

    // ai
    public static final String AI_ASSISTANT_USE = "ai.assistant.use";
    public static final String AI_HR_TOOLS = "ai.hr.tools";
    public static final String AI_ACTION_CONFIRM = "ai.action.confirm";
    public static final String AI_FEATURES_MANAGE = "ai.features.manage";
    public static final String AI_PROVIDER_MANAGE = "ai.provider.manage";
    public static final String AI_USAGE_READ = "ai.usage.read";

    // employees
    public static final String EMPLOYEE_TEAM_READ = "employee.team.read";
    public static final String EMPLOYEE_ORG_READ = "employee.org.read";
    public static final String EMPLOYEE_MANAGE = "employee.manage";

    // leave
    public static final String LEAVE_SELF = "leave.self";
    public static final String LEAVE_TEAM_READ = "leave.team.read";
    public static final String LEAVE_TEAM_DECIDE = "leave.team.decide";
    public static final String LEAVE_ORG_READ = "leave.org.read";
    public static final String LEAVE_ORG_DECIDE = "leave.org.decide";
    public static final String LEAVE_CALENDAR_TEAM = "leave.calendar.team";
    public static final String LEAVE_CALENDAR_ORG = "leave.calendar.org";
    public static final String LEAVE_REPORT_TEAM = "leave.report.team";
    public static final String LEAVE_REPORT_ORG = "leave.report.org";
    public static final String LEAVE_REPORT_EXPORT = "leave.report.export";
    public static final String LEAVE_CONFIG_MANAGE = "leave.config.manage";
    public static final String LEAVE_BALANCE_ADJUST = "leave.balance.adjust";
    public static final String LEAVE_EXCEPTION_MANAGE = "leave.exception.manage";
    public static final String LEAVE_MEDICAL_READ = "leave.medical.read";

    // example attendance module
    public static final String ATTENDANCE_READ = "attendance.read";
}
