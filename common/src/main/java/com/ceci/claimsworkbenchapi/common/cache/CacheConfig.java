package com.ceci.claimsworkbenchapi.common.cache;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.cache.CaffeineCacheMetrics;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.support.NoOpCacheManager;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
@EnableCaching(proxyTargetClass = true)
@EnableConfigurationProperties(CacheProperties.class)
public class CacheConfig {

    @Bean
    public CacheManager cacheManager(
            CacheProperties properties,
            ObjectProvider<MeterRegistry> meterRegistryProvider
    ) {
        if (!properties.isEnabled()) {
            return new NoOpCacheManager();
        }

        MeterRegistry meterRegistry = meterRegistryProvider.getIfAvailable();
        List<CaffeineCache> caches = List.of(
                buildCaffeineCache(CacheNames.CLAIMS_DETAIL, properties.claimsDetail(), meterRegistry),
                buildCaffeineCache(CacheNames.CLAIMS_SUMMARY, properties.claimsSummary(), meterRegistry),
                buildCaffeineCache(CacheNames.CLAIMS_LIST, properties.claimsList(), meterRegistry),
                buildCaffeineCache(CacheNames.DOCUMENTS_LIST, properties.documentsList(), meterRegistry),
                buildCaffeineCache(CacheNames.WORKFLOW_EVENTS, properties.workflowEvents(), meterRegistry)
        );

        SimpleCacheManager cacheManager = new SimpleCacheManager();
        cacheManager.setCaches(caches);
        cacheManager.initializeCaches();
        return cacheManager;
    }

    private static CaffeineCache buildCaffeineCache(
            String name,
            CacheProperties.CacheSpec spec,
            MeterRegistry meterRegistry
    ) {
        Cache<Object, Object> nativeCache = Caffeine.newBuilder()
                .maximumSize(spec.maximumSize())
                .expireAfterWrite(spec.ttl())
                .recordStats()
                .build();
        if (meterRegistry != null) {
            CaffeineCacheMetrics.monitor(meterRegistry, nativeCache, name);
        }
        return new CaffeineCache(name, nativeCache);
    }
}
