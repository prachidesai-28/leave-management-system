package com.hrp.platform.security;

import com.hrp.platform.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    public static final String REFRESH_COOKIE = "hrp_refresh";
    /** Custom header required on cookie-authenticated endpoints; browsers cannot send it cross-site without a CORS preflight. */
    public static final String CSRF_HEADER = "X-HRP-Request";

    private final AuthService auth;
    private final SecurityProperties props;
    private final CurrentUserProvider users;
    private final Map<String, Window> loginAttemptsByIp = new ConcurrentHashMap<>();
    private final int loginAttemptsPerWindow;

    public AuthController(AuthService auth, SecurityProperties props, CurrentUserProvider users,
                          @org.springframework.beans.factory.annotation.Value("${hrp.security.login-attempts-per-ip:20}") int loginAttemptsPerWindow) {
        this.loginAttemptsPerWindow = loginAttemptsPerWindow;
        this.auth = auth;
        this.props = props;
        this.users = users;
    }

    public record LoginRequest(@NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(max = 128) String password) {}

    public record TokenResponse(String accessToken, String tokenType, long expiresIn, AuthService.UserSummary user) {}

    public record ChangePasswordRequest(@NotBlank String currentPassword, @NotBlank @Size(min = 10, max = 128) String newPassword) {}

    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
        rateLimit(request.getRemoteAddr());
        AuthService.Session session = auth.login(body.email(), body.password(), request.getHeader(HttpHeaders.USER_AGENT));
        setRefreshCookie(response, session.refreshToken(), props.refreshTokenTtl());
        return new TokenResponse(session.accessToken(), "Bearer", session.expiresIn(), session.user());
    }

    @PostMapping("/refresh")
    public TokenResponse refresh(@CookieValue(name = REFRESH_COOKIE, required = false) String token,
                                 HttpServletRequest request, HttpServletResponse response) {
        requireCsrfHeader(request);
        try {
            AuthService.Session session = auth.refresh(token, request.getHeader(HttpHeaders.USER_AGENT));
            setRefreshCookie(response, session.refreshToken(), props.refreshTokenTtl());
            return new TokenResponse(session.accessToken(), "Bearer", session.expiresIn(), session.user());
        } catch (ApiException e) {
            setRefreshCookie(response, "", Duration.ZERO);
            throw e;
        }
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@CookieValue(name = REFRESH_COOKIE, required = false) String token,
                       HttpServletRequest request, HttpServletResponse response) {
        requireCsrfHeader(request);
        auth.logout(token);
        setRefreshCookie(response, "", Duration.ZERO);
    }

    @GetMapping("/me")
    public AuthService.UserSummary me() {
        return auth.describe(users.get());
    }

    @PostMapping("/change-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(@Valid @RequestBody ChangePasswordRequest body) {
        auth.changePassword(users.get(), body.currentPassword(), body.newPassword());
    }

    private void setRefreshCookie(HttpServletResponse response, String value, Duration maxAge) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE, value)
                .httpOnly(true)
                .secure(props.cookieSecure())
                .sameSite("Strict")
                .path("/api/v1/auth")
                .maxAge(maxAge)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private static void requireCsrfHeader(HttpServletRequest request) {
        if (!"1".equals(request.getHeader(CSRF_HEADER))) {
            throw ApiException.forbidden("Missing request verification header");
        }
    }

    /** Coarse in-memory per-IP limiter (default 20 attempts / 5 minutes) on top of per-account lockout. */
    private void rateLimit(String ip) {
        long now = System.currentTimeMillis();
        Window w = loginAttemptsByIp.compute(ip, (k, old) ->
                old == null || now - old.start > 300_000 ? new Window(now, 1) : new Window(old.start, old.count + 1));
        if (w.count > loginAttemptsPerWindow) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many sign-in attempts. Try again in a few minutes.");
        }
        if (loginAttemptsByIp.size() > 10_000) loginAttemptsByIp.clear();
    }

    private record Window(long start, int count) {}
}
