package com.hrp.platform.integrations;

import com.hrp.platform.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * SSRF protection for connector destinations: HTTPS only, host allowlist, no credentials in URL,
 * and every resolved address must be public (unless private networks are explicitly allowed).
 * Validation is repeated immediately before each outbound call to narrow DNS-rebinding windows,
 * and HTTP redirects are never followed.
 */
@Component
public class UrlSafetyValidator {

    private final List<String> allowedHosts;
    private final boolean allowPrivate;

    public UrlSafetyValidator(@Value("${hrp.integrations.allowed-hosts:}") List<String> allowedHosts,
                              @Value("${hrp.integrations.allow-private-networks:false}") boolean allowPrivate) {
        this.allowedHosts = allowedHosts.stream().map(s -> s.trim().toLowerCase(Locale.ROOT)).filter(s -> !s.isEmpty()).toList();
        this.allowPrivate = allowPrivate;
    }

    public URI validate(String url) {
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            throw reject("The URL is not valid");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) throw reject("Only https:// destinations are allowed");
        if (uri.getRawUserInfo() != null) throw reject("Credentials must not be embedded in the URL");
        String host = uri.getHost();
        if (host == null || host.isBlank()) throw reject("The URL must include a host");
        host = host.toLowerCase(Locale.ROOT);
        if (uri.getPort() != -1 && uri.getPort() != 443) throw reject("Only the default HTTPS port is allowed");
        if (!isAllowlisted(host)) throw reject("Host " + host + " is not on the approved destination list");
        try {
            InetAddress[] addresses = InetAddress.getAllByName(host);
            if (!allowPrivate && Arrays.stream(addresses).anyMatch(UrlSafetyValidator::isNonPublic)) {
                throw reject("The destination resolves to a private or reserved network address");
            }
        } catch (UnknownHostException e) {
            throw reject("The destination host could not be resolved");
        }
        return uri;
    }

    boolean isAllowlisted(String host) {
        for (String pattern : allowedHosts) {
            if (pattern.startsWith("*.")) {
                String suffix = pattern.substring(1);
                if (host.endsWith(suffix) && host.length() > suffix.length()) return true;
            } else if (pattern.equals(host)) {
                return true;
            }
        }
        return false;
    }

    static boolean isNonPublic(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress()) {
            return true;
        }
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            int first = b[0] & 0xff, second = b[1] & 0xff;
            if (first == 100 && second >= 64 && second <= 127) return true; // carrier-grade NAT
            if (first == 0 || first >= 240) return true;                    // "this" network / reserved
            if (first == 169 && second == 254) return true;                  // metadata endpoints
            if (first == 192 && second == 0 && (b[2] & 0xff) == 0) return true;
            if (first == 198 && (second == 18 || second == 19)) return true; // benchmarking
        }
        if (a instanceof Inet6Address) {
            if ((b[0] & 0xfe) == 0xfc) return true; // unique local fc00::/7
            boolean mapped = true;
            for (int i = 0; i < 10; i++) if (b[i] != 0) { mapped = false; break; }
            if (mapped && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff) {
                try {
                    return isNonPublic(InetAddress.getByAddress(Arrays.copyOfRange(b, 12, 16)));
                } catch (UnknownHostException e) {
                    return true;
                }
            }
        }
        return false;
    }

    private static ApiException reject(String message) {
        return ApiException.unprocessable("UNSAFE_DESTINATION", message);
    }
}
