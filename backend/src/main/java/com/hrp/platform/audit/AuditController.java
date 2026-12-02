package com.hrp.platform.audit;

import com.hrp.platform.common.PageResponse;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/audit")
public class AuditController {

    private final AuditLogRepository repository;
    private final CurrentUserProvider users;

    public AuditController(AuditLogRepository repository, CurrentUserProvider users) {
        this.repository = repository;
        this.users = users;
    }

    public record AuditEntry(UUID id, UUID actorUserId, String actorType, String action, String resourceType,
                             String resourceId, Map<String, Object> details, String correlationId, Instant createdAt) {}

    @GetMapping
    public PageResponse<AuditEntry> search(@RequestParam(required = false) String action,
                                           @RequestParam(required = false) String resourceType,
                                           @RequestParam(required = false) String resourceId,
                                           @RequestParam(required = false) String actorType,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
                                           @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(required = false) Integer size) {
        CurrentUser user = users.require(Permissions.AUDIT_READ);
        Instant end = to != null ? to : Instant.now().plus(1, ChronoUnit.MINUTES);
        Instant start = from != null ? from : end.minus(90, ChronoUnit.DAYS);
        return PageResponse.of(repository.search(user.organizationId(), blank(action), blank(resourceType), blank(resourceId),
                        blank(actorType), start, end, PageRequest.of(Math.max(0, page), PageResponse.clampSize(size))),
                a -> new AuditEntry(a.getId(), a.getActorUserId(), a.getActorType(), a.getAction(), a.getResourceType(),
                        a.getResourceId(), a.getDetails(), a.getCorrelationId(), a.getCreatedAt()));
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
