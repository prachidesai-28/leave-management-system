package com.hrp.hr.leave.domain;

import java.time.Instant;
import java.util.UUID;

/** Document metadata without content (safe to list). */
public record DocumentMeta(UUID id, UUID leaveRequestId, String fileName, String contentType, long sizeBytes, Instant createdAt) {}
