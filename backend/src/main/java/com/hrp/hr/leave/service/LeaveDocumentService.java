package com.hrp.hr.leave.service;

import com.hrp.hr.leave.domain.*;
import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.security.CurrentUser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.time.Clock;
import java.util.*;

/** Supporting documents: size/type-restricted, magic-byte checked, access-controlled and audited. */
@Service
public class LeaveDocumentService {

    private final LeaveDocumentRepository documents;
    private final LeaveRequestRepository requests;
    private final LeaveTypeRepository types;
    private final LeaveSettingsRepository settings;
    private final LeaveAccess access;
    private final AuditService audit;
    private final Clock clock;
    private final Set<String> allowedTypes;

    public LeaveDocumentService(LeaveDocumentRepository documents, LeaveRequestRepository requests, LeaveTypeRepository types,
                                LeaveSettingsRepository settings, LeaveAccess access, AuditService audit, Clock clock,
                                @Value("${hrp.documents.allowed-content-types}") List<String> allowedTypes) {
        this.documents = documents;
        this.requests = requests;
        this.types = types;
        this.settings = settings;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
        this.allowedTypes = new HashSet<>(allowedTypes);
    }

    @Transactional
    public DocumentMeta upload(CurrentUser user, UUID requestId, String fileName, String contentType, byte[] content) {
        LeaveRequest r = requests.findByIdAndOrganizationId(requestId, user.organizationId()).orElseThrow(() -> ApiException.notFound("Leave request"));
        if (!r.getEmployeeId().equals(user.employeeId())) throw ApiException.forbidden("Only the requester can attach documents");
        if (r.getStatus() != LeaveStatus.DRAFT && r.getStatus() != LeaveStatus.PENDING && r.getStatus() != LeaveStatus.APPROVED) {
            throw ApiException.conflict("REQUEST_CLOSED", "Documents cannot be attached to a " + r.getStatus().name().toLowerCase() + " request");
        }
        int max = settings.findById(user.organizationId()).map(LeaveSettings::getMaxDocumentBytes).orElse(5 * 1024 * 1024);
        if (content.length == 0) throw ApiException.badRequest("EMPTY_FILE", "The file is empty");
        if (content.length > max) throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "The file exceeds the maximum size");
        if (documents.countByLeaveRequestId(requestId) >= 5) throw ApiException.unprocessable("TOO_MANY_FILES", "At most 5 documents can be attached");
        String detected = sniff(content);
        if (detected == null || !allowedTypes.contains(detected)) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_FILE", "Only PDF, PNG and JPEG files are accepted");
        }
        String safeName = sanitize(fileName);
        LeaveDocument doc = new LeaveDocument(user.organizationId(), requestId, safeName, detected, content, sha256(content),
                user.userId(), clock.instant());
        documents.save(doc);
        audit.record(user, "leave.document.uploaded", "leave_request", requestId, Map.of("documentId", doc.getId().toString(), "sizeBytes", content.length));
        return new DocumentMeta(doc.getId(), requestId, safeName, detected, content.length, doc.getCreatedAt());
    }

    @Transactional(readOnly = true)
    public List<DocumentMeta> list(CurrentUser user, UUID requestId) {
        LeaveRequest r = requests.findByIdAndOrganizationId(requestId, user.organizationId()).orElseThrow(() -> ApiException.notFound("Leave request"));
        access.requireView(user, r);
        return documents.metaForRequest(requestId);
    }

    @Transactional
    public LeaveDocument download(CurrentUser user, UUID requestId, UUID documentId) {
        LeaveRequest r = requests.findByIdAndOrganizationId(requestId, user.organizationId()).orElseThrow(() -> ApiException.notFound("Leave request"));
        access.requireView(user, r);
        LeaveType type = types.findById(r.getLeaveTypeId()).orElseThrow();
        if (!access.canSeeSensitive(user, r, type)) throw ApiException.forbidden("Medical documents are restricted");
        LeaveDocument doc = documents.findByIdAndLeaveRequestId(documentId, requestId).orElseThrow(() -> ApiException.notFound("Document"));
        audit.record(user, "leave.document.downloaded", "leave_request", requestId, Map.of("documentId", documentId.toString()));
        return doc;
    }

    /** Detects the real content type from magic bytes; the client-declared type is not trusted. */
    static String sniff(byte[] b) {
        if (b.length >= 5 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F' && b[4] == '-') return "application/pdf";
        if (b.length >= 8 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return "image/png";
        if (b.length >= 3 && (b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xD8 && (b[2] & 0xff) == 0xFF) return "image/jpeg";
        return null;
    }

    static String sanitize(String name) {
        String base = name == null ? "document" : name.replaceAll("[\\\\/]", "_");
        base = base.replaceAll("[^A-Za-z0-9._ -]", "_").trim();
        if (base.isEmpty()) base = "document";
        return base.length() > 120 ? base.substring(base.length() - 120) : base;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
