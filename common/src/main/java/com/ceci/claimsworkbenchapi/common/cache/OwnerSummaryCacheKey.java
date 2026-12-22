package com.ceci.claimsworkbenchapi.common.cache;

import java.util.Objects;
import java.util.UUID;

public record OwnerSummaryCacheKey(
        UUID ownerUserId
) implements OwnerScopedCacheKey {

    public OwnerSummaryCacheKey {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
    }
}
