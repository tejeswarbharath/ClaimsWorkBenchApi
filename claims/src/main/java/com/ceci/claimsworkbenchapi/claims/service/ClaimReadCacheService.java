package com.ceci.claimsworkbenchapi.claims.service;

import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimDetailResponse;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimSummaryItemDto;
import com.ceci.claimsworkbenchapi.claims.dto.DashboardSummaryResponse;
import com.ceci.claimsworkbenchapi.claims.dto.MarketExposureDto;
import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimingAsset;
import com.ceci.claimsworkbenchapi.claims.entity.Market;
import com.ceci.claimsworkbenchapi.claims.mapper.ClaimMapper;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimAggregateProjection;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimRepository;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimSpecifications;
import com.ceci.claimsworkbenchapi.common.cache.CacheNames;
import com.ceci.claimsworkbenchapi.common.cache.OwnerClaimListCacheKey;
import com.ceci.claimsworkbenchapi.common.dto.PagedResponse;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ClaimReadCacheService {

    private final ClaimRepository claimRepository;
    private final ClaimMapper claimMapper;

    @Cacheable(
            cacheNames = CacheNames.CLAIMS_DETAIL,
            key = "new com.ceci.claimsworkbenchapi.common.cache.OwnerClaimCacheKey(#currentUser.id(), #claimId)"
    )
    @Transactional(readOnly = true)
    public ClaimDetailResponse getClaimDetail(AuthenticatedUser currentUser, UUID claimId) {
        Claim claim = claimRepository.findWithDetailsByIdAndOwnerUserId(claimId, currentUser.id())
                .orElseThrow(() -> new ResourceNotFoundException("Claim not found: " + claimId));
        return claimMapper.toDetailResponse(claim, currentUser);
    }

    @Cacheable(
            cacheNames = CacheNames.CLAIMS_SUMMARY,
            key = "new com.ceci.claimsworkbenchapi.common.cache.OwnerSummaryCacheKey(#currentUser.id())"
    )
    @Transactional(readOnly = true)
    public DashboardSummaryResponse getDashboardSummary(AuthenticatedUser currentUser) {
        List<ClaimAggregateProjection> rows = claimRepository.aggregateSummaryByOwnerUserId(currentUser.id());

        long totalClaims = 0L;
        long openClaimsCount = 0L;
        long deniedClaimsCount = 0L;
        long completedClaimsCount = 0L;
        BigDecimal openEstimatedRepairCosts = BigDecimal.ZERO;
        BigDecimal openTotalInsuredSum = BigDecimal.ZERO;
        Map<MarketCurrencyKey, ExposureAccumulator> exposures = new LinkedHashMap<>();

        for (ClaimAggregateProjection row : rows) {
            long count = row.getClaimCount();
            BigDecimal repairSum = nonNullAmount(row.getRepairSum());
            BigDecimal insuredSum = nonNullAmount(row.getInsuredSum());
            totalClaims += count;

            ClaimStatus status = row.getStatus();
            if (status == ClaimStatus.DENIED) {
                deniedClaimsCount += count;
            } else if (status == ClaimStatus.CUSTOMER_CLAIM_SUCCESSFUL) {
                completedClaimsCount += count;
            } else if (status != null && status.isOpen()) {
                openClaimsCount += count;
                openEstimatedRepairCosts = openEstimatedRepairCosts.add(repairSum);
                openTotalInsuredSum = openTotalInsuredSum.add(insuredSum);

                MarketCurrencyKey key = new MarketCurrencyKey(row.getMarket(), row.getCurrency());
                exposures.computeIfAbsent(key, ignored -> new ExposureAccumulator(row.getMarket(), row.getCurrency()))
                        .add(count, repairSum, insuredSum);
            }
        }

        List<MarketExposureDto> marketExposures = exposures.values().stream()
                .map(ExposureAccumulator::toDto)
                .sorted(Comparator.comparing((MarketExposureDto dto) -> dto.market().name())
                        .thenComparing(MarketExposureDto::currency))
                .toList();

        return new DashboardSummaryResponse(
                totalClaims,
                openClaimsCount,
                deniedClaimsCount,
                completedClaimsCount,
                openEstimatedRepairCosts,
                openTotalInsuredSum,
                marketExposures
        );
    }

    @Cacheable(
            cacheNames = CacheNames.CLAIMS_LIST,
            key = "#cacheKey"
    )
    @Transactional(readOnly = true)
    public PagedResponse<ClaimSummaryItemDto> listClaims(
            OwnerClaimListCacheKey cacheKey,
            String search,
            ClaimStatus status,
            Market market,
            ClaimingAsset asset,
            String adjuster,
            Pageable sanitizedPageable
    ) {
        Specification<Claim> specification = ClaimSpecifications.withFilters(
                cacheKey.ownerUserId(),
                search,
                status,
                market,
                asset,
                adjuster
        );
        Page<Claim> page = claimRepository.findAll(specification, sanitizedPageable);
        return claimMapper.toPagedResponse(page);
    }

    private static BigDecimal nonNullAmount(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }

    private record MarketCurrencyKey(Market market, String currency) {
    }

    private static final class ExposureAccumulator {
        private final Market market;
        private final String currency;
        private long openClaimCount;
        private BigDecimal estimatedRepairCosts = BigDecimal.ZERO;
        private BigDecimal totalInsuredSum = BigDecimal.ZERO;

        private ExposureAccumulator(Market market, String currency) {
            this.market = market;
            this.currency = currency;
        }

        private void add(long count, BigDecimal repairSum, BigDecimal insuredSum) {
            this.openClaimCount += count;
            this.estimatedRepairCosts = this.estimatedRepairCosts.add(repairSum);
            this.totalInsuredSum = this.totalInsuredSum.add(insuredSum);
        }

        private MarketExposureDto toDto() {
            return new MarketExposureDto(
                    market,
                    market.getDisplayName(),
                    currency,
                    openClaimCount,
                    estimatedRepairCosts,
                    totalInsuredSum
            );
        }
    }
}
