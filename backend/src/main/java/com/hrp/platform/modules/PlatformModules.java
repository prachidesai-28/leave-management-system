package com.hrp.platform.modules;

import com.hrp.platform.modules.ModuleDescriptor.ModuleKind;
import com.hrp.platform.modules.ModuleDescriptor.NavigationEntry;
import com.hrp.platform.modules.ModuleDescriptor.PermissionDefinition;
import com.hrp.platform.security.Permissions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/** Descriptors for the platform core modules. Core modules are always active. */
@Configuration
public class PlatformModules {

    public static final String IDENTITY = "platform.identity";
    public static final String NOTIFICATIONS = "platform.notifications";
    public static final String AI = "platform.ai";
    public static final String INTEGRATIONS = "platform.integrations";
    public static final String MODULES = "platform.modules";

    @Bean
    public HrModule identityModule() {
        return () -> new ModuleDescriptor(IDENTITY, "Identity & Access", "1.0.0", "v1", ModuleKind.CORE,
                "Authentication, roles, permissions, organization context and audit logging.", true, List.of(),
                List.of(PermissionDefinition.of(Permissions.PLATFORM_USERS_MANAGE, "Manage user accounts and role assignments"),
                        PermissionDefinition.sensitive(Permissions.AUDIT_READ, "Read the audit log")),
                List.of(new NavigationEntry("audit", "Audit log", "/admin/audit", "ScrollText", "Administration", 900,
                                List.of(Permissions.AUDIT_READ)),
                        new NavigationEntry("users", "Users & HR", "/admin/users", "UserCog", "Administration", 910,
                                List.of(Permissions.PLATFORM_USERS_MANAGE))),
                List.of("/api/v1/auth", "/api/v1/audit", "/api/v1/platform/users"), List.of(), List.of());
    }

    @Bean
    public HrModule notificationsModule() {
        return () -> new ModuleDescriptor(NOTIFICATIONS, "Notifications", "1.0.0", "v1", ModuleKind.CORE,
                "In-app notifications with retried channel delivery and template registration.", true,
                List.of(new ModuleDescriptor.Dependency(IDENTITY, ">=1.0.0 <2.0.0")),
                List.of(PermissionDefinition.of(Permissions.NOTIFICATION_SELF, "Read own notifications"),
                        PermissionDefinition.of(Permissions.NOTIFICATION_SEND, "Send administrative notifications")),
                List.of(), List.of("/api/v1/notifications"), List.of(), List.of());
    }

    @Bean
    public HrModule aiModule() {
        return () -> new ModuleDescriptor(AI, "AI Orchestration", "1.0.0", "v1", ModuleKind.CORE,
                "Provider-independent AI layer: tool registry, structured outputs, action proposals and usage auditing.", true,
                List.of(new ModuleDescriptor.Dependency(IDENTITY, ">=1.0.0 <2.0.0")),
                List.of(PermissionDefinition.of(Permissions.AI_ASSISTANT_USE, "Use the AI assistant within own permissions"),
                        PermissionDefinition.of(Permissions.AI_HR_TOOLS, "Use organization-scope HR AI tools"),
                        PermissionDefinition.of(Permissions.AI_ACTION_CONFIRM, "Confirm AI-prepared actions (still subject to each action's own permission)"),
                        PermissionDefinition.of(Permissions.AI_FEATURES_MANAGE, "Enable or disable AI features and limits"),
                        PermissionDefinition.sensitive(Permissions.AI_PROVIDER_MANAGE, "Configure AI providers and credentials"),
                        PermissionDefinition.of(Permissions.AI_USAGE_READ, "Read AI usage and audit statistics")),
                List.of(new NavigationEntry("ai", "AI Copilot", "/ai", "Sparkles", "Workspace", 40, List.of(Permissions.AI_ASSISTANT_USE)),
                        new NavigationEntry("ai-admin", "AI settings", "/admin/ai", "Bot", "Administration", 930,
                                List.of(Permissions.AI_FEATURES_MANAGE, Permissions.AI_PROVIDER_MANAGE, Permissions.AI_USAGE_READ))),
                List.of("/api/v1/ai"), List.of(), List.of());
    }

    @Bean
    public HrModule integrationsModule() {
        return () -> new ModuleDescriptor(INTEGRATIONS, "Integrations", "1.0.0", "v1", ModuleKind.CORE,
                "Controlled connector framework with encrypted credentials, SSRF-safe outbound calls and signed webhooks.", true,
                List.of(new ModuleDescriptor.Dependency(IDENTITY, ">=1.0.0 <2.0.0")),
                List.of(PermissionDefinition.sensitive(Permissions.INTEGRATION_MANAGE, "Manage external connectors and credentials")),
                List.of(new NavigationEntry("integrations", "Integrations", "/admin/integrations", "Plug", "Administration", 940,
                        List.of(Permissions.INTEGRATION_MANAGE))),
                List.of("/api/v1/integrations"), List.of(), List.of());
    }

    @Bean
    public HrModule modulesModule() {
        return () -> new ModuleDescriptor(MODULES, "Module Registry", "1.0.0", "v1", ModuleKind.CORE,
                "Module discovery, dependency validation, activation, navigation and domain-event delivery.", true,
                List.of(new ModuleDescriptor.Dependency(IDENTITY, ">=1.0.0 <2.0.0")),
                List.of(PermissionDefinition.sensitive(Permissions.MODULE_MANAGE, "Activate and deactivate modules"),
                        PermissionDefinition.of(Permissions.PLATFORM_HEALTH_READ, "Read platform health, event delivery and module failures")),
                List.of(new NavigationEntry("modules", "Modules", "/admin/modules", "Blocks", "Administration", 920,
                        List.of(Permissions.MODULE_MANAGE, Permissions.PLATFORM_HEALTH_READ))),
                List.of(), List.of("module.activated", "module.deactivated"), List.of());
    }
}
