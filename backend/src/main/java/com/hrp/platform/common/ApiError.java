package com.hrp.platform.common;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Consistent error envelope returned by every endpoint. */
public record ApiError(
        String code,
        String message,
        int status,
        String correlationId,
        Instant timestamp,
        List<ApiException.FieldViolation> fieldErrors,
        Map<String, Object> details) {
}
