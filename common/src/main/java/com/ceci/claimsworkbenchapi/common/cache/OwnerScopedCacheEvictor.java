package com.ceci.claimsworkbenchapi.common.cache;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class OwnerScopedCacheEvictor {

    private final CacheManager cacheManager;
    private final MeterRegistry meterRegistry;
    private final ConcurrentHashMap<String, Counter> evictionCounters = new ConcurrentHashMap<>();

    @Autowired
    public OwnerScopedCacheEvictor(
            ObjectProvider<CacheManager> cacheManagerProvider,
            ObjectProvider<MeterRegistry> meterRegistryProvider
    ) {
        this(
                cacheManagerProvider.getIfAvailable(),
                meterRegistryProvider.getIfAvailable(SimpleMeterRegistry::new)
        );
    }

    public OwnerScopedCacheEvictor(CacheManager cacheManager, MeterRegistry meterRegistry) {
        this.cacheManager = cacheManager;
        this.meterRegistry = Objects.requireNonNull(meterRegistry, "MeterRegistry must not be null");
    }

    @Caching(evict = {
            @CacheEvict(
                    cacheNames = CacheNames.CLAIMS_DETAIL,
                    key = "new com.ceci.claimsworkbenchapi.common.cache.OwnerClaimCacheKey(#ownerUserId, #claimId)",
                    condition = "#ownerUserId != null && #claimId != null"
            ),
            @CacheEvict(
                    cacheNames = CacheNames.WORKFLOW_EVENTS,
                    key = "new com.ceci.claimsworkbenchapi.common.cache.OwnerClaimCacheKey(#ownerUserId, #claimId)",
                    condition = "#ownerUserId != null && #claimId != null"
            ),
            @CacheEvict(
                    cacheNames = CacheNames.CLAIMS_SUMMARY,
                    key = "new com.ceci.claimsworkbenchapi.common.cache.OwnerSummaryCacheKey(#ownerUserId)",
                    condition = "#ownerUserId != null"
            )
    })
    public void evictOnClaimMutation(UUID ownerUserId, UUID claimId) {
        if (ownerUserId == null || claimId == null) {
            return;
        }
        evictOwnerScopedEntries(CacheNames.CLAIMS_LIST, ownerUserId);
        recordEviction("claim");
    }

    @CacheEvict(
            cacheNames = CacheNames.DOCUMENTS_LIST,
            key = "new com.ceci.claimsworkbenchapi.common.cache.OwnerClaimCacheKey(#ownerUserId, #claimId)",
            condition = "#ownerUserId != null && #claimId != null"
    )
    public void evictOnDocumentMutation(UUID ownerUserId, UUID claimId) {
        if (ownerUserId == null || claimId == null) {
            return;
        }
        recordEviction("document");
    }

    /**
     * Evicts workbench-wide summary/list caches and per-viewer detail/event entries for a mutated claim
     * so both Admin and Contributor immediately observe updates created or approved by either role.
     */
    public void evictOnWorkbenchClaimMutation(UUID claimId) {
        if (claimId == null) {
            return;
        }
        evictByClaimId(CacheNames.CLAIMS_DETAIL, claimId);
        evictByClaimId(CacheNames.WORKFLOW_EVENTS, claimId);
        clearCache(CacheNames.CLAIMS_SUMMARY);
        clearCache(CacheNames.CLAIMS_LIST);
        recordEviction("claim");
    }

    /**
     * Evicts per-viewer document list cache entries for the given claim across all viewers.
     */
    public void evictOnWorkbenchDocumentMutation(UUID claimId) {
        if (claimId == null) {
            return;
        }
        evictByClaimId(CacheNames.DOCUMENTS_LIST, claimId);
        recordEviction("document");
    }

    public void evictOwnerScopedEntries(String cacheName, UUID ownerUserId) {
        if (cacheManager == null || ownerUserId == null) {
            return;
        }
        Cache cache = cacheManager.getCache(cacheName);
        if (cache == null) {
            return;
        }
        if (cache instanceof CaffeineCache caffeineCache) {
            caffeineCache.getNativeCache()
                    .asMap()
                    .keySet()
                    .removeIf(key -> key instanceof OwnerScopedCacheKey scopedKey
                            && ownerUserId.equals(scopedKey.ownerUserId()));
            return;
        }
        cache.clear();
    }

    private void evictByClaimId(String cacheName, UUID claimId) {
        if (cacheManager == null || claimId == null) {
            return;
        }
        Cache cache = cacheManager.getCache(cacheName);
        if (cache == null) {
            return;
        }
        if (cache instanceof CaffeineCache caffeineCache) {
            caffeineCache.getNativeCache()
                    .asMap()
                    .keySet()
                    .removeIf(key -> key instanceof OwnerClaimCacheKey claimKey
                            && claimId.equals(claimKey.claimId()));
            return;
        }
        cache.clear();
    }

    private void clearCache(String cacheName) {
        if (cacheManager == null) {
            return;
        }
        Cache cache = cacheManager.getCache(cacheName);
        if (cache != null) {
            cache.clear();
        }
    }

    private void recordEviction(String scope) {
        Counter counter = evictionCounters.computeIfAbsent(scope, key ->
                Counter.builder("claims.cache.evictions")
                        .description("Number of owner-scoped cache evictions triggered by mutations")
                        .tag("scope", key)
                        .register(meterRegistry)
        );
        counter.increment();
    }
}
