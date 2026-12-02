package com.hrp.platform.modules;

import java.util.List;

/**
 * Static metadata a module ships with. This is the contract every module (core, business or example)
 * implements; see docs/MODULE_DEVELOPER_GUIDE.md.
 *
 * @param id            stable identifier, e.g. "hr.leave"
 * @param version       semantic version of the module package
 * @param apiVersion    REST API major version the module serves (e.g. "v1")
 * @param apiPrefixes   URL prefixes owned by the module; requests are rejected while the module is inactive
 * @param defaultActive whether a fresh installation activates the module automatically
 */
public record ModuleDescriptor(
        String id,
        String name,
        String version,
        String apiVersion,
        ModuleKind kind,
        String description,
        boolean defaultActive,
        List<Dependency> dependencies,
        List<PermissionDefinition> permissions,
        List<NavigationEntry> navigation,
        List<String> apiPrefixes,
        List<String> publishedEvents,
        List<String> consumedEvents) {

    public enum ModuleKind { CORE, BUSINESS, EXAMPLE, PLANNED }

    /** @param versionRange space-separated comparators, e.g. ">=1.0.0 <2.0.0" */
    public record Dependency(String moduleId, String versionRange) {}

    public record PermissionDefinition(String code, String description, boolean sensitive) {
        public static PermissionDefinition of(String code, String description) {
            return new PermissionDefinition(code, description, false);
        }
        public static PermissionDefinition sensitive(String code, String description) {
            return new PermissionDefinition(code, description, true);
        }
    }

    /**
     * @param anyPermission the entry is shown if the user holds at least one of these permissions
     * @param section       grouping in the sidebar ("Workspace", "Team", "HR", "Platform")
     */
    public record NavigationEntry(String id, String label, String path, String icon, String section, int order,
                                  List<String> anyPermission) {}
}
