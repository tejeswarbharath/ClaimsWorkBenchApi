package com.ceci.claimsworkbenchapi.workflow.repository;

import com.ceci.claimsworkbenchapi.workflow.entity.ClaimEvent;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Append-only repository for immutable ClaimEvent audit records.
 * Exposes only insert and read operations (no update or delete methods).
 */
public interface ClaimEventRepository extends Repository<ClaimEvent, UUID> {

    ClaimEvent save(ClaimEvent event);

    Optional<ClaimEvent> findById(UUID id);

    @EntityGraph(attributePaths = {"actorUser"})
    List<ClaimEvent> findByClaimIdOrderByCreatedAtAsc(UUID claimId);

    @EntityGraph(attributePaths = {"actorUser"})
    List<ClaimEvent> findByClaimIdAndClaimOwnerUserIdOrderByCreatedAtAsc(UUID claimId, UUID ownerUserId);
}
