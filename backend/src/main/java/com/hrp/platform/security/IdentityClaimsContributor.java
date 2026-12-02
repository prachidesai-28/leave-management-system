package com.hrp.platform.security;

import java.util.Optional;
import java.util.UUID;

/**
 * Extension point that lets the hr.employees module attach the user's employee reference to the
 * identity without the platform core depending on that module.
 */
public interface IdentityClaimsContributor {
    Optional<UUID> employeeIdForUser(UUID organizationId, UUID userId);
}
