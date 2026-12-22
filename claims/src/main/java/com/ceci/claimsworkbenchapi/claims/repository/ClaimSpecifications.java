package com.ceci.claimsworkbenchapi.claims.repository;

import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimingAsset;
import com.ceci.claimsworkbenchapi.claims.entity.Market;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class ClaimSpecifications {

    private static final char LIKE_ESCAPE = '\\';

    private ClaimSpecifications() {
    }

    public static Specification<Claim> withFilters(
            UUID ownerUserId,
            String search,
            ClaimStatus status,
            Market market,
            ClaimingAsset asset,
            String adjuster
    ) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (ownerUserId != null) {
                predicates.add(cb.equal(root.get("ownerUser").get("id"), ownerUserId));
            }

            Join<Object, Object> claimantJoin = root.join("claimant", JoinType.INNER);
            Join<Object, Object> policyJoin = root.join("policy", JoinType.INNER);

            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (market != null) {
                predicates.add(cb.equal(policyJoin.get("market"), market));
            }
            if (asset != null) {
                predicates.add(cb.equal(root.get("claimingAsset"), asset));
            }
            if (adjuster != null && !adjuster.isBlank()) {
                String pattern = containsPattern(adjuster);
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("claimAdjusterEmail")), pattern, LIKE_ESCAPE),
                        cb.like(cb.lower(root.get("claimAdjusterName")), pattern, LIKE_ESCAPE)
                ));
            }
            if (search != null && !search.isBlank()) {
                String trimmed = search.trim();
                String pattern = containsPattern(trimmed);
                List<Predicate> searchOr = new ArrayList<>();
                searchOr.add(cb.like(cb.lower(claimantJoin.get("name")), pattern, LIKE_ESCAPE));
                searchOr.add(cb.like(cb.lower(claimantJoin.get("email")), pattern, LIKE_ESCAPE));
                searchOr.add(cb.like(cb.lower(policyJoin.get("insuranceName")), pattern, LIKE_ESCAPE));
                searchOr.add(cb.like(cb.lower(root.get("incidentLocation")), pattern, LIKE_ESCAPE));
                searchOr.add(cb.like(cb.lower(root.get("partnerRepairCompany")), pattern, LIKE_ESCAPE));
                searchOr.add(cb.like(cb.lower(root.get("claimAdjusterName")), pattern, LIKE_ESCAPE));
                searchOr.add(cb.like(cb.lower(root.get("claimAdjusterEmail")), pattern, LIKE_ESCAPE));

                UUID parsedId = tryParseUuid(trimmed);
                if (parsedId != null) {
                    searchOr.add(cb.equal(root.get("id"), parsedId));
                }
                predicates.add(cb.or(searchOr.toArray(Predicate[]::new)));
            }

            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static String containsPattern(String raw) {
        String normalized = raw.trim().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return "%" + normalized + "%";
    }

    private static UUID tryParseUuid(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
