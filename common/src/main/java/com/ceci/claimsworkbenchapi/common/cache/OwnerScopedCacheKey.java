package com.ceci.claimsworkbenchapi.common.cache;

import java.util.UUID;

public sealed interface OwnerScopedCacheKey
        permits OwnerClaimCacheKey, OwnerSummaryCacheKey, OwnerClaimListCacheKey {

    /**
     * Sentinel identifier used for workbench-wide shared views visible to both Admin and Contributor.
     */
    UUID SHARED_WORKBENCH_ID = UUID.fromString("00000000-0000-0000-0000-000000000000");

    UUID ownerUserId();
}
