package com.ceci.claimsworkbenchapi.common.cache;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

public record OwnerClaimListCacheKey(
        UUID ownerUserId,
        String search,
        String status,
        String market,
        String asset,
        String adjuster,
        int page,
        int size,
        String sort
) implements OwnerScopedCacheKey {

    public OwnerClaimListCacheKey {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        search = normalizeFilterText(search);
        status = normalizeEnumName(status);
        market = normalizeEnumName(market);
        asset = normalizeEnumName(asset);
        adjuster = normalizeFilterText(adjuster);
        sort = (sort == null || sort.isBlank()) ? "UNSORTED" : sort.trim();
    }

    private static String normalizeFilterText(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizeEnumName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }
}
