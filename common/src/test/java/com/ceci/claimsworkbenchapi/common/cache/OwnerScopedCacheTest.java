package com.ceci.claimsworkbenchapi.common.cache;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class OwnerScopedCacheTest {

    @Test
    void configuresBoundedCaffeineCachesWithMetricsAndOwnerSelectiveEviction() {
        try (AnnotationConfigApplicationContext context =
                     new AnnotationConfigApplicationContext(TestCacheContext.class)) {
            CacheManager cacheManager = context.getBean(CacheManager.class);
            OwnerScopedCacheEvictor evictor = context.getBean(OwnerScopedCacheEvictor.class);
            SimpleMeterRegistry meterRegistry = context.getBean(SimpleMeterRegistry.class);

            assertThat(cacheManager.getCacheNames()).containsExactlyInAnyOrderElementsOf(CacheNames.ALL);
            for (String name : CacheNames.ALL) {
                assertThat(cacheManager.getCache(name)).isInstanceOf(CaffeineCache.class);
            }

            UUID userA = UUID.fromString("11111111-1111-1111-1111-111111111111");
            UUID userB = UUID.fromString("22222222-2222-2222-2222-222222222222");
            UUID claimA = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
            UUID claimB = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

            OwnerClaimCacheKey detailKeyA = new OwnerClaimCacheKey(userA, claimA);
            OwnerClaimCacheKey detailKeyB = new OwnerClaimCacheKey(userB, claimA);
            OwnerSummaryCacheKey summaryKeyA = new OwnerSummaryCacheKey(userA);
            OwnerSummaryCacheKey summaryKeyB = new OwnerSummaryCacheKey(userB);
            OwnerClaimListCacheKey listKeyA1 = new OwnerClaimListCacheKey(
                    userA, "  Police Report ", "SUBMITTED", "US", "CARS", "Sam", 0, 20, "createdAt: DESC"
            );
            OwnerClaimListCacheKey listKeyA2 = new OwnerClaimListCacheKey(
                    userA, "police report", "submitted", "us", "cars", "sam", 0, 20, "createdAt: DESC"
            );
            OwnerClaimListCacheKey listKeyB = new OwnerClaimListCacheKey(
                    userB, "police report", "SUBMITTED", "US", "CARS", "sam", 0, 20, "createdAt: DESC"
            );

            assertThat(listKeyA1).isEqualTo(listKeyA2);
            assertThat(listKeyA1).isNotEqualTo(listKeyB);
            assertThat(detailKeyA).isNotEqualTo(detailKeyB);

            Cache detailCache = cacheManager.getCache(CacheNames.CLAIMS_DETAIL);
            Cache summaryCache = cacheManager.getCache(CacheNames.CLAIMS_SUMMARY);
            Cache listCache = cacheManager.getCache(CacheNames.CLAIMS_LIST);
            Cache documentsCache = cacheManager.getCache(CacheNames.DOCUMENTS_LIST);
            Cache eventsCache = cacheManager.getCache(CacheNames.WORKFLOW_EVENTS);

            detailCache.put(detailKeyA, "user-a-detail");
            detailCache.put(detailKeyB, "user-b-detail");
            summaryCache.put(summaryKeyA, "user-a-summary");
            summaryCache.put(summaryKeyB, "user-b-summary");
            listCache.put(listKeyA1, "user-a-list");
            listCache.put(listKeyB, "user-b-list");
            documentsCache.put(new OwnerClaimCacheKey(userA, claimA), "user-a-docs");
            documentsCache.put(new OwnerClaimCacheKey(userB, claimB), "user-b-docs");
            eventsCache.put(detailKeyA, "user-a-events");
            eventsCache.put(detailKeyB, "user-b-events");

            // Claim/workflow mutation for userA evicts ONLY userA's claim/summary/list/events entries
            evictor.evictOnClaimMutation(userA, claimA);

            assertThat(detailCache.get(detailKeyA)).isNull();
            assertThat(summaryCache.get(summaryKeyA)).isNull();
            assertThat(listCache.get(listKeyA1)).isNull();
            assertThat(eventsCache.get(detailKeyA)).isNull();

            // userB entries stay cached cleanly without disturbance
            assertThat(detailCache.get(detailKeyB, String.class)).isEqualTo("user-b-detail");
            assertThat(summaryCache.get(summaryKeyB, String.class)).isEqualTo("user-b-summary");
            assertThat(listCache.get(listKeyB, String.class)).isEqualTo("user-b-list");
            assertThat(eventsCache.get(detailKeyB, String.class)).isEqualTo("user-b-events");

            // Document upload mutation evicts ONLY (userA, claimA) from documents::list
            evictor.evictOnDocumentMutation(userA, claimA);
            assertThat(documentsCache.get(new OwnerClaimCacheKey(userA, claimA))).isNull();
            assertThat(documentsCache.get(new OwnerClaimCacheKey(userB, claimB), String.class)).isEqualTo("user-b-docs");

            assertThat(meterRegistry.get("claims.cache.evictions").tag("scope", "claim").counter().count())
                    .isEqualTo(1.0d);
            assertThat(meterRegistry.get("claims.cache.evictions").tag("scope", "document").counter().count())
                    .isEqualTo(1.0d);
            assertThat(meterRegistry.find("cache.size").tag("cache", CacheNames.CLAIMS_DETAIL).gauge())
                    .isNotNull();

            // Shared workbench eviction clears claimA across ALL viewers while keeping unrelated claimB docs
            detailCache.put(detailKeyA, "a");
            detailCache.put(detailKeyB, "b");
            summaryCache.put(new OwnerSummaryCacheKey(OwnerScopedCacheKey.SHARED_WORKBENCH_ID), "shared-summary");
            documentsCache.put(new OwnerClaimCacheKey(userA, claimA), "a-docs");
            documentsCache.put(new OwnerClaimCacheKey(userB, claimA), "b-on-a-docs");
            documentsCache.put(new OwnerClaimCacheKey(userB, claimB), "b-on-b-docs");

            evictor.evictOnWorkbenchClaimMutation(claimA);
            assertThat(detailCache.get(detailKeyA)).isNull();
            assertThat(detailCache.get(detailKeyB)).isNull();
            assertThat(summaryCache.get(new OwnerSummaryCacheKey(OwnerScopedCacheKey.SHARED_WORKBENCH_ID))).isNull();

            evictor.evictOnWorkbenchDocumentMutation(claimA);
            assertThat(documentsCache.get(new OwnerClaimCacheKey(userA, claimA))).isNull();
            assertThat(documentsCache.get(new OwnerClaimCacheKey(userB, claimA))).isNull();
            assertThat(documentsCache.get(new OwnerClaimCacheKey(userB, claimB), String.class)).isEqualTo("b-on-b-docs");
        }
    }

    @Configuration
    @Import({CacheConfig.class, OwnerScopedCacheEvictor.class})
    static class TestCacheContext {

        @Bean
        SimpleMeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }
    }
}
