package com.hrp.platform.ai.provider;

/** Any provider failure (timeout, rate limit, auth, outage). Callers fall back to deterministic behaviour. */
public class ProviderException extends RuntimeException {

    public enum Kind { TIMEOUT, RATE_LIMITED, AUTH, UNAVAILABLE, NOT_FOUND, INVALID_RESPONSE, NOT_CONFIGURED }

    private final Kind kind;

    public ProviderException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public ProviderException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
