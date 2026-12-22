package com.ceci.claimsworkbenchapi.common.cache;

import java.util.Objects;
import java.util.UUID;

public record OwnerClaimCacheKey(
        UUID ownerUserId,
        UUID claimId
) implements OwnerScopedCacheKey {

    public OwnerClaimCacheKey {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        Objects.requireNonNull(claimId, "claimId must not be null");
    }
}
