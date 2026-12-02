package com.hrp.platform.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Issues and validates short-lived HS256 access tokens. */
@Service
public class JwtService {

    public static final String ISSUER = "hrp";

    private final SecretKey key;
    private final JwtEncoder encoder;
    private final JwtDecoder decoder;
    private final SecurityProperties props;
    private final Clock clock;

    public JwtService(SecurityProperties props, Clock clock) {
        if (props.jwtSecret() == null || props.jwtSecret().isBlank()) {
            throw new IllegalStateException("hrp.security.jwt-secret (JWT_SECRET) must be configured");
        }
        byte[] raw = Base64.getDecoder().decode(props.jwtSecret());
        if (raw.length < 32) throw new IllegalStateException("JWT secret must be at least 32 bytes");
        this.key = new SecretKeySpec(raw, "HmacSHA256");
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        NimbusJwtDecoder nimbus = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        // Expiry is checked against the application clock (the same clock that issues tokens).
        JwtTimestampValidator timestamps = new JwtTimestampValidator();
        timestamps.setClock(clock);
        nimbus.setJwtValidator(new org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator<>(timestamps, new JwtIssuerValidator(ISSUER)));
        this.decoder = nimbus;
        this.props = props;
        this.clock = clock;
    }

    public String issueAccessToken(AppUser user, UUID employeeId) {
        Instant now = clock.instant();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .subject(user.getId().toString())
                .issuedAt(now)
                .expiresAt(now.plus(props.accessTokenTtl()))
                .id(UUID.randomUUID().toString())
                .claim("org", user.getOrganizationId().toString())
                .claim("name", user.getDisplayName())
                .claim("email", user.getEmail())
                .claim("roles", List.copyOf(user.getRoles()));
        if (employeeId != null) claims.claim("emp", employeeId.toString());
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }

    public long accessTokenTtlSeconds() {
        return props.accessTokenTtl().toSeconds();
    }

    public JwtDecoder decoder() {
        return decoder;
    }

    public static CurrentUser toCurrentUser(Jwt jwt, RolePermissionService permissions) {
        List<String> roles = jwt.getClaimAsStringList("roles");
        Set<String> roleSet = roles == null ? Set.of() : Set.copyOf(roles);
        String emp = jwt.getClaimAsString("emp");
        return new CurrentUser(
                UUID.fromString(jwt.getSubject()),
                UUID.fromString(jwt.getClaimAsString("org")),
                emp == null ? null : UUID.fromString(emp),
                jwt.getClaimAsString("email"),
                jwt.getClaimAsString("name"),
                roleSet,
                permissions.permissionsFor(roleSet));
    }
}
