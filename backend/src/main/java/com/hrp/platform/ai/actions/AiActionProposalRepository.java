package com.hrp.platform.ai.actions;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AiActionProposalRepository extends JpaRepository<AiActionProposal, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from AiActionProposal p where p.id = :id and p.organizationId = :orgId")
    Optional<AiActionProposal> findForUpdate(UUID id, UUID orgId);

    List<AiActionProposal> findTop50ByOrganizationIdOrderByCreatedAtDesc(UUID organizationId);

    List<AiActionProposal> findTop50ByOrganizationIdAndProposedByOrderByCreatedAtDesc(UUID organizationId, UUID proposedBy);
}
