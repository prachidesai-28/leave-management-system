package com.hrp.platform.security;

import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

@Service
public class AuthService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final AppUserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final SecurityProperties props;
    private final AuditService audit;
    private final RolePermissionService permissions;
    private final List<IdentityClaimsContributor> contributors;
    private final Clock clock;
    /** Hash used to equalize timing for unknown accounts. */
    private final String dummyHash;

    public AuthService(AppUserRepository users, RefreshTokenRepository refreshTokens, PasswordEncoder encoder, JwtService jwt,
                       SecurityProperties props, AuditService audit, RolePermissionService permissions,
                       List<IdentityClaimsContributor> contributors, Clock clock) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.encoder = encoder;
        this.jwt = jwt;
        this.props = props;
        this.audit = audit;
        this.permissions = permissions;
        this.contributors = contributors;
        this.clock = clock;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    public record Session(String accessToken, long expiresIn, String refreshToken, UserSummary user) {}

    public record UserSummary(UUID id, UUID organizationId, UUID employeeId, String email, String displayName,
                              Set<String> roles, Set<String> permissions) {}

    @Transactional(noRollbackFor = ApiException.class)
    public Session login(String email, String password, String userAgent) {
        Instant now = clock.instant();
        Optional<AppUser> found = users.findByEmail(email.trim());
        if (found.isEmpty()) {
            encoder.matches(password, dummyHash);
            audit.recordIndependent(null, null, "auth.login.failed", "user", null, Map.of("reason", "unknown_account"));
            throw invalidCredentials();
        }
        AppUser user = found.get();
        if (user.isLocked(now)) {
            audit.recordIndependent(user.getOrganizationId(), user.getId(), "auth.login.locked", "user", user.getId(), Map.of());
            throw new ApiException(HttpStatus.LOCKED, "ACCOUNT_LOCKED", "Too many failed attempts. Try again later.");
        }
        if (!encoder.matches(password, user.getPasswordHash()) || !user.isActive()) {
            user.recordFailedLogin(props.maxFailedLogins(), now.plus(props.lockoutDuration()));
            users.save(user);
            audit.recordIndependent(user.getOrganizationId(), user.getId(), "auth.login.failed", "user", user.getId(),
                    Map.of("reason", user.isActive() ? "bad_password" : "inactive"));
            throw invalidCredentials();
        }
        user.recordSuccessfulLogin(now);
        if (encoder.upgradeEncoding(user.getPasswordHash())) user.setPasswordHash(encoder.encode(password));
        users.save(user);
        audit.recordIndependent(user.getOrganizationId(), user.getId(), "auth.login.succeeded", "user", user.getId(), Map.of());
        return issue(user, UUID.randomUUID(), userAgent);
    }

    /**
     * Rotates the refresh token. Presenting an already-rotated token is treated as theft:
     * the whole token family is revoked.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public Session refresh(String rawToken, String userAgent) {
        if (rawToken == null || rawToken.isBlank()) throw unauthenticated();
        Instant now = clock.instant();
        RefreshToken token = refreshTokens.findByHashForUpdate(hash(rawToken)).orElseThrow(this::unauthenticated);
        if (token.getRevokedAt() != null) {
            refreshTokens.revokeFamily(token.getFamilyId(), now);
            audit.recordIndependent(null, token.getUserId(), "auth.refresh.reuse_detected", "user", token.getUserId(), Map.of());
            throw unauthenticated();
        }
        if (!token.isUsable(now)) throw unauthenticated();
        AppUser user = users.findById(token.getUserId()).filter(AppUser::isActive).orElseThrow(this::unauthenticated);
        Session session = issue(user, token.getFamilyId(), userAgent);
        token.revoke(now, null);
        refreshTokens.save(token);
        return session;
    }

    @Transactional
    public void logout(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) return;
        refreshTokens.findByHashForUpdate(hash(rawToken))
                .ifPresent(t -> refreshTokens.revokeFamily(t.getFamilyId(), clock.instant()));
    }

    @Transactional
    public void changePassword(CurrentUser current, String currentPassword, String newPassword) {
        AppUser user = users.findById(current.userId()).orElseThrow(() -> ApiException.notFound("User"));
        if (!encoder.matches(currentPassword, user.getPasswordHash())) {
            throw ApiException.badRequest("INVALID_PASSWORD", "Current password is incorrect");
        }
        validatePasswordStrength(newPassword);
        user.setPasswordHash(encoder.encode(newPassword));
        users.save(user);
        refreshTokens.revokeAllForUser(user.getId(), clock.instant());
        audit.record(current, "auth.password.changed", "user", user.getId(), Map.of());
    }

    public UserSummary describe(CurrentUser user) {
        return new UserSummary(user.userId(), user.organizationId(), user.employeeId(), user.email(), user.displayName(),
                user.roles(), user.permissions());
    }

    public static void validatePasswordStrength(String password) {
        if (password == null || password.length() < 10 || password.length() > 128
                || password.chars().noneMatch(Character::isDigit) || password.chars().noneMatch(Character::isLetter)) {
            throw ApiException.badRequest("WEAK_PASSWORD", "Password must be 10-128 characters and include letters and digits");
        }
    }

    private Session issue(AppUser user, UUID familyId, String userAgent) {
        Instant now = clock.instant();
        UUID employeeId = contributors.stream()
                .map(c -> c.employeeIdForUser(user.getOrganizationId(), user.getId()))
                .flatMap(Optional::stream).findFirst().orElse(null);
        String raw = randomToken();
        refreshTokens.save(new RefreshToken(UUID.randomUUID(), user.getId(), familyId, hash(raw),
                now.plus(props.refreshTokenTtl()), now, userAgent));
        String access = jwt.issueAccessToken(user, employeeId);
        Set<String> perms = permissions.permissionsFor(user.getRoles());
        return new Session(access, jwt.accessTokenTtlSeconds(), raw,
                new UserSummary(user.getId(), user.getOrganizationId(), employeeId, user.getEmail(), user.getDisplayName(),
                        Set.copyOf(user.getRoles()), perms));
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String raw) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Email or password is incorrect");
    }

    private ApiException unauthenticated() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "SESSION_EXPIRED", "Your session has expired. Please sign in again.");
    }
}
