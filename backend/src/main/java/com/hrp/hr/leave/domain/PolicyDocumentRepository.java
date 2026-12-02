package com.hrp.hr.leave.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PolicyDocumentRepository extends JpaRepository<PolicyDocument, UUID> {
    List<PolicyDocument> findByOrganizationIdOrderByCreatedAtDesc(UUID organizationId);
    List<PolicyDocument> findByOrganizationIdAndStatus(UUID organizationId, PolicyDocument.Status status);
    Optional<PolicyDocument> findByIdAndOrganizationId(UUID id, UUID organizationId);
}
