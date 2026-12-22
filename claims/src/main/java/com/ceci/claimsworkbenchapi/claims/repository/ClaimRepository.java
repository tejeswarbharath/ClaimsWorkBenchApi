package com.ceci.claimsworkbenchapi.claims.repository;

import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ClaimRepository extends JpaRepository<Claim, UUID>, JpaSpecificationExecutor<Claim> {

    @EntityGraph(attributePaths = {"claimant", "policy", "ownerUser"})
    Optional<Claim> findWithDetailsById(UUID id);

    Optional<Claim> findByIdAndOwnerUserId(UUID id, UUID ownerUserId);

    @EntityGraph(attributePaths = {"claimant", "policy"})
    Optional<Claim> findWithDetailsByIdAndOwnerUserId(UUID id, UUID ownerUserId);

    @Override
    @EntityGraph(attributePaths = {"claimant", "policy"})
    Page<Claim> findAll(Specification<Claim> spec, Pageable pageable);

    Page<Claim> findByOwnerUserId(UUID ownerUserId, Pageable pageable);

    long countByOwnerUserIdAndStatusIn(UUID ownerUserId, Collection<ClaimStatus> statuses);

    @Query("""
            SELECT c.status AS status,
                   p.market AS market,
                   p.currency AS currency,
                   COUNT(c.id) AS claimCount,
                   SUM(c.estimatedTotalRepairCosts) AS repairSum,
                   SUM(c.totalInsuredSum) AS insuredSum
            FROM Claim c
            JOIN c.policy p
            GROUP BY c.status, p.market, p.currency
            """)
    List<ClaimAggregateProjection> aggregateSummaryAll();

    @Query("""
            SELECT c.status AS status,
                   p.market AS market,
                   p.currency AS currency,
                   COUNT(c.id) AS claimCount,
                   SUM(c.estimatedTotalRepairCosts) AS repairSum,
                   SUM(c.totalInsuredSum) AS insuredSum
            FROM Claim c
            JOIN c.policy p
            WHERE c.ownerUser.id = :ownerUserId
            GROUP BY c.status, p.market, p.currency
            """)
    List<ClaimAggregateProjection> aggregateSummaryByOwnerUserId(@Param("ownerUserId") UUID ownerUserId);
}
