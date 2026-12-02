package com.hrp.hr.leave.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LeaveDocumentRepository extends JpaRepository<LeaveDocument, UUID> {

    @Query("""
            select new com.hrp.hr.leave.domain.DocumentMeta(d.id, d.leaveRequestId, d.fileName,
                   d.contentType, d.sizeBytes, d.createdAt)
            from LeaveDocument d where d.leaveRequestId = :requestId order by d.createdAt""")
    List<DocumentMeta> metaForRequest(UUID requestId);

    @Query("select distinct d.leaveRequestId from LeaveDocument d where d.leaveRequestId in :requestIds")
    List<UUID> requestsWithDocuments(Collection<UUID> requestIds);

    long countByLeaveRequestId(UUID requestId);

    Optional<LeaveDocument> findByIdAndLeaveRequestId(UUID id, UUID requestId);
}
