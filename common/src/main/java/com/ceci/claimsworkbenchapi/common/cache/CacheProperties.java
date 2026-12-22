package com.ceci.claimsworkbenchapi.common.cache;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@Validated
@ConfigurationProperties(prefix = "app.cache")
public record CacheProperties(
        Boolean enabled,
        @Valid CacheSpec claimsDetail,
        @Valid CacheSpec claimsSummary,
        @Valid CacheSpec claimsList,
        @Valid CacheSpec documentsList,
        @Valid CacheSpec workflowEvents
) {

    public CacheProperties {
        enabled = enabled == null ? Boolean.TRUE : enabled;
        claimsDetail = claimsDetail == null ? new CacheSpec(5_000L, Duration.ofSeconds(120)) : claimsDetail;
        claimsSummary = claimsSummary == null ? new CacheSpec(2_000L, Duration.ofSeconds(60)) : claimsSummary;
        claimsList = claimsList == null ? new CacheSpec(5_000L, Duration.ofSeconds(45)) : claimsList;
        documentsList = documentsList == null ? new CacheSpec(5_000L, Duration.ofSeconds(120)) : documentsList;
        workflowEvents = workflowEvents == null ? new CacheSpec(5_000L, Duration.ofSeconds(120)) : workflowEvents;
    }

    public boolean isEnabled() {
        return Boolean.TRUE.equals(enabled);
    }

    public record CacheSpec(
            @Min(1) long maximumSize,
            Duration ttl
    ) {
        public CacheSpec {
            maximumSize = maximumSize <= 0 ? 1_000L : maximumSize;
            ttl = (ttl == null || ttl.isNegative() || ttl.isZero()) ? Duration.ofSeconds(60) : ttl;
        }
    }
}
