package com.ceci.claimsworkbenchapi.documents.repository;

import com.ceci.claimsworkbenchapi.documents.entity.ClaimDocument;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ClaimDocumentRepository extends JpaRepository<ClaimDocument, UUID> {

    List<ClaimDocument> findByClaimIdAndClaimOwnerUserIdOrderByUploadedAtDesc(UUID claimId, UUID ownerUserId);

    Optional<ClaimDocument> findByIdAndClaimIdAndClaimOwnerUserId(UUID id, UUID claimId, UUID ownerUserId);
}
