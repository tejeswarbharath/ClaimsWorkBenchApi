package com.ceci.claimsworkbenchapi.claims.repository;

import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

public interface ClaimRepository extends JpaRepository<Claim, UUID>, JpaSpecificationExecutor<Claim> {

    Optional<Claim> findByIdAndOwnerUserId(UUID id, UUID ownerUserId);

    Page<Claim> findByOwnerUserId(UUID ownerUserId, Pageable pageable);

    long countByOwnerUserIdAndStatusIn(UUID ownerUserId, Collection<ClaimStatus> statuses);
}
