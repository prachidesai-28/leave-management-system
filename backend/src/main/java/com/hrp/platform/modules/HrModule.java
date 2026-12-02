package com.hrp.platform.modules;

import java.util.List;

/**
 * Implemented by every installed module (a Spring bean in a trusted, versioned application package).
 * Modules are never uploaded as executable code at runtime.
 */
public interface HrModule {

    ModuleDescriptor descriptor();

    /** Returns configuration problems that must block activation. Empty when configuration is valid. */
    default List<String> validateConfiguration() {
        return List.of();
    }

    /** Lightweight health probe; must not throw. */
    default ModuleHealth health() {
        return ModuleHealth.up();
    }

    record ModuleHealth(String status, String detail) {
        public static ModuleHealth up() { return new ModuleHealth("UP", null); }
        public static ModuleHealth degraded(String detail) { return new ModuleHealth("DEGRADED", detail); }
        public static ModuleHealth down(String detail) { return new ModuleHealth("DOWN", detail); }
    }
}
