package com.hrp.platform.security;

import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.Clock;
import java.time.Instant;
import java.util.*;

/** Platform-level account administration: role assignment and account status. */
@RestController
@RequestMapping("/api/v1/platform/users")
public class UserAdminController {

    private final AppUserRepository users;
    private final RolePermissionService roles;
    private final RefreshTokenRepository refreshTokens;
    private final CurrentUserProvider current;
    private final AuditService audit;
    private final Clock clock;

    public UserAdminController(AppUserRepository users, RolePermissionService roles, RefreshTokenRepository refreshTokens,
                               CurrentUserProvider current, AuditService audit, Clock clock) {
        this.users = users;
        this.roles = roles;
        this.refreshTokens = refreshTokens;
        this.current = current;
        this.audit = audit;
        this.clock = clock;
    }

    public record UserView(UUID id, String email, String displayName, String status, Set<String> roles, Instant lastLoginAt) {}

    public record RolesRequest(@NotNull Set<String> roles) {}

    public record StatusRequest(@NotNull @Pattern(regexp = "ACTIVE|DISABLED") String status) {}

    public record RoleView(String code, Set<String> permissions) {}

    @GetMapping
    public List<UserView> list() {
        CurrentUser me = current.require(Permissions.PLATFORM_USERS_MANAGE);
        return users.findByOrganizationIdOrderByDisplayName(me.organizationId()).stream().map(UserAdminController::view).toList();
    }

    @GetMapping("/roles")
    public List<RoleView> roleDefinitions() {
        current.require(Permissions.PLATFORM_USERS_MANAGE);
        Map<String, Set<String>> grants = roles.grants();
        return roles.roles().stream().map(r -> new RoleView(r, grants.getOrDefault(r, Set.of()))).toList();
    }

    @PutMapping("/{id}/roles")
    @Transactional
    public UserView setRoles(@PathVariable UUID id, @Valid @RequestBody RolesRequest body) {
        CurrentUser me = current.require(Permissions.PLATFORM_USERS_MANAGE);
        AppUser user = users.findByIdAndOrganizationId(id, me.organizationId()).orElseThrow(() -> ApiException.notFound("User"));
        Set<String> known = new HashSet<>(roles.roles());
        if (!known.containsAll(body.roles())) throw ApiException.badRequest("UNKNOWN_ROLE", "One or more roles do not exist");
        if (user.getId().equals(me.userId()) && me.roles().contains("PLATFORM_ADMIN") && !body.roles().contains("PLATFORM_ADMIN")) {
            throw ApiException.unprocessable("SELF_LOCKOUT", "You cannot remove your own platform administrator role");
        }
        Set<String> before = new TreeSet<>(user.getRoles());
        user.setRoles(body.roles());
        users.save(user);
        refreshTokens.revokeAllForUser(user.getId(), clock.instant());
        audit.record(me, "user.roles.changed", "user", id, Map.of("before", before, "after", new TreeSet<>(body.roles())));
        return view(user);
    }

    @PutMapping("/{id}/status")
    @Transactional
    public UserView setStatus(@PathVariable UUID id, @Valid @RequestBody StatusRequest body) {
        CurrentUser me = current.require(Permissions.PLATFORM_USERS_MANAGE);
        if (id.equals(me.userId())) throw ApiException.unprocessable("SELF_LOCKOUT", "You cannot change your own account status");
        AppUser user = users.findByIdAndOrganizationId(id, me.organizationId()).orElseThrow(() -> ApiException.notFound("User"));
        user.setStatus(body.status());
        users.save(user);
        if ("DISABLED".equals(body.status())) refreshTokens.revokeAllForUser(id, clock.instant());
        audit.record(me, "user.status.changed", "user", id, Map.of("status", body.status()));
        return view(user);
    }

    private static UserView view(AppUser u) {
        return new UserView(u.getId(), u.getEmail(), u.getDisplayName(), u.getStatus(), new TreeSet<>(u.getRoles()), u.getLastLoginAt());
    }
}
