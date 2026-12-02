package com.hrp.platform.security;

import java.util.Set;
import java.util.UUID;

/**
 * Authenticated principal. organizationId comes from the server-issued token, never from client input.
 */
public record CurrentUser(
        UUID userId,
        UUID organizationId,
        UUID employeeId,
        String email,
        String displayName,
        Set<String> roles,
        Set<String> permissions) {

    public boolean has(String permission) {
        return permissions.contains(permission);
    }

    public boolean hasAny(String... perms) {
        for (String p : perms) if (permissions.contains(p)) return true;
        return false;
    }
}
