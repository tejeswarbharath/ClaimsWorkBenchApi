package com.ceci.claimsworkbenchapi.documents.repository;

import com.ceci.claimsworkbenchapi.documents.entity.ClaimDocument;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ClaimDocumentRepository extends JpaRepository<ClaimDocument, UUID> {

    @EntityGraph(attributePaths = {"uploadedByUser"})
    List<ClaimDocument> findByClaimIdOrderByUploadedAtDesc(UUID claimId);

    @EntityGraph(attributePaths = {"uploadedByUser"})
    Optional<ClaimDocument> findByIdAndClaimId(UUID id, UUID claimId);

    boolean existsByClaimId(UUID claimId);

    @EntityGraph(attributePaths = {"uploadedByUser"})
    List<ClaimDocument> findByClaimIdAndClaimOwnerUserIdOrderByUploadedAtDesc(UUID claimId, UUID ownerUserId);

    @EntityGraph(attributePaths = {"uploadedByUser"})
    Optional<ClaimDocument> findByIdAndClaimIdAndClaimOwnerUserId(UUID id, UUID claimId, UUID ownerUserId);
}
