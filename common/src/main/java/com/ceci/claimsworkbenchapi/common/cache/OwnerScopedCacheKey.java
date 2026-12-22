package com.ceci.claimsworkbenchapi.common.cache;

import java.util.UUID;

/**
 * Marker contract ensuring every cached domain entry includes the authenticated ownerUserId
 * so cross-user cache leakage is structurally prevented and single-owner eviction is safe.
 */
public interface OwnerScopedCacheKey {

    UUID ownerUserId();
}
