package com.ceci.claimsworkbenchapi.claims.service;

import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import com.ceci.claimsworkbenchapi.auth.service.CurrentUserProvider;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimCreatedDomainEvent;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimDetailResponse;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimSummaryItemDto;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimUpsertRequest;
import com.ceci.claimsworkbenchapi.claims.dto.DashboardSummaryResponse;
import com.ceci.claimsworkbenchapi.claims.dto.MarketExposureDto;
import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.entity.Claimant;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimingAsset;
import com.ceci.claimsworkbenchapi.claims.entity.Market;
import com.ceci.claimsworkbenchapi.claims.entity.MarketReference;
import com.ceci.claimsworkbenchapi.claims.entity.Policy;
import com.ceci.claimsworkbenchapi.claims.mapper.ClaimMapper;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimAggregateProjection;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimRepository;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimSpecifications;
import com.ceci.claimsworkbenchapi.claims.repository.MarketReferenceRepository;
import com.ceci.claimsworkbenchapi.common.dto.PagedResponse;
import com.ceci.claimsworkbenchapi.common.exception.BusinessValidationException;
import com.ceci.claimsworkbenchapi.common.exception.ConflictException;
import com.ceci.claimsworkbenchapi.common.exception.ForbiddenOperationException;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import com.ceci.claimsworkbenchapi.common.exception.UnauthorizedException;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ClaimService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final Sort DEFAULT_SORT = Sort.by(Sort.Direction.DESC, "createdAt");

    private static final Map<String, String> ALLOWED_SORT_FIELDS = Map.ofEntries(
            Map.entry("createdAt", "createdAt"),
            Map.entry("updatedAt", "updatedAt"),
            Map.entry("status", "status"),
            Map.entry("claimingAsset", "claimingAsset"),
            Map.entry("incidentType", "incidentType"),
            Map.entry("estimatedTotalRepairCosts", "estimatedTotalRepairCosts"),
            Map.entry("totalInsuredSum", "totalInsuredSum"),
            Map.entry("claimAdjusterName", "claimAdjusterName"),
            Map.entry("claimAdjusterEmail", "claimAdjusterEmail"),
            Map.entry("claimantName", "claimant.name"),
            Map.entry("claimantEmail", "claimant.email"),
            Map.entry("insuranceName", "policy.insuranceName"),
            Map.entry("market", "policy.market"),
            Map.entry("currency", "policy.currency")
    );

    private final ClaimRepository claimRepository;
    private final UserAccountRepository userAccountRepository;
    private final MarketReferenceRepository marketReferenceRepository;
    private final ClaimMapper claimMapper;
    private final CurrentUserProvider currentUserProvider;
    private final ApplicationEventPublisher applicationEventPublisher;

    @Transactional
    public ClaimDetailResponse createClaim(ClaimUpsertRequest request) {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        UserAccount owner = userAccountRepository.findById(currentUser.id())
                .orElseThrow(() -> new UnauthorizedException("Authenticated user account no longer exists"));

        String resolvedCurrency = resolveAndValidateCurrency(request.market(), request.currency());
        Claimant claimant = claimMapper.toClaimant(request);
        Policy policy = claimMapper.toPolicy(request, resolvedCurrency);
        Claim claim = claimMapper.toNewClaim(request, owner, claimant, policy);

        Claim saved = claimRepository.saveAndFlush(claim);
        applicationEventPublisher.publishEvent(
                new ClaimCreatedDomainEvent(saved.getId(), currentUser.id(), "Claim submitted")
        );

        return claimMapper.toDetailResponse(saved, currentUser);
    }

    @Transactional(readOnly = true)
    public ClaimDetailResponse getClaim(UUID claimId) {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        Claim claim = findOwnedClaim(claimId, currentUser.id());
        return claimMapper.toDetailResponse(claim, currentUser);
    }

    @Transactional(readOnly = true)
    public PagedResponse<ClaimSummaryItemDto> listClaims(
            String search,
            ClaimStatus status,
            Market market,
            ClaimingAsset asset,
            String adjuster,
            Pageable pageable
    ) {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        Pageable sanitizedPageable = sanitizePageable(pageable);

        Specification<Claim> specification = ClaimSpecifications.withFilters(
                currentUser.id(),
                search,
                status,
                market,
                asset,
                adjuster
        );
        Page<Claim> page = claimRepository.findAll(specification, sanitizedPageable);
        return claimMapper.toPagedResponse(page);
    }

    @Transactional(readOnly = true)
    public DashboardSummaryResponse getDashboardSummary() {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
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

    @Transactional
    public ClaimDetailResponse updateClaim(UUID claimId, ClaimUpsertRequest request, String ifMatchHeader) {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        Claim claim = findOwnedClaim(claimId, currentUser.id());

        if (!claimMapper.canEdit(claim, currentUser.role())) {
            throw new ForbiddenOperationException("Contributor can only edit claims in SUBMITTED status");
        }

        Long expectedVersion = resolveExpectedVersion(ifMatchHeader, request.version());
        if (!Objects.equals(claim.getVersion(), expectedVersion)) {
            throw new ConflictException(
                    "Claim version mismatch: current version is " + claim.getVersion()
                            + " but request specified " + expectedVersion
            );
        }

        String resolvedCurrency = resolveAndValidateCurrency(request.market(), request.currency());
        claimMapper.updateClaimant(claim.getClaimant(), request);
        claimMapper.updatePolicy(claim.getPolicy(), request, resolvedCurrency);
        claimMapper.updateClaimFields(claim, request);
        claim.setUpdatedAt(Instant.now());

        try {
            Claim saved = claimRepository.saveAndFlush(claim);
            return claimMapper.toDetailResponse(saved, currentUser);
        } catch (ObjectOptimisticLockingFailureException ex) {
            throw new ConflictException("Claim was modified concurrently; reload and retry");
        }
    }

    private Claim findOwnedClaim(UUID claimId, UUID ownerUserId) {
        return claimRepository.findWithDetailsByIdAndOwnerUserId(claimId, ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Claim not found: " + claimId));
    }

    private String resolveAndValidateCurrency(Market market, String requestedCurrency) {
        Optional<MarketReference> marketReference = marketReferenceRepository.findById(market.name());
        if (marketReference.isPresent() && !marketReference.get().isActive()) {
            throw new BusinessValidationException("Selected market is inactive: " + market.name());
        }

        String expectedCurrency = marketReference
                .map(MarketReference::getCurrencyCode)
                .orElse(market.getCurrencyCode());

        if (requestedCurrency != null) {
            String normalized = requestedCurrency.trim().toUpperCase(Locale.ROOT);
            if (normalized.isEmpty()) {
                throw new BusinessValidationException("Currency must not be blank when provided");
            }
            if (!normalized.equals(expectedCurrency)) {
                throw new BusinessValidationException(
                        "Currency " + normalized + " does not match market "
                                + market.name() + " (" + expectedCurrency + ")"
                );
            }
        }
        return expectedCurrency;
    }

    private Pageable sanitizePageable(Pageable pageable) {
        if (pageable == null || pageable.isUnpaged()) {
            return PageRequest.of(0, 20, DEFAULT_SORT);
        }
        if (pageable.getPageNumber() < 0) {
            throw new BusinessValidationException("Page index must not be negative");
        }
        if (pageable.getPageSize() < 1 || pageable.getPageSize() > MAX_PAGE_SIZE) {
            throw new BusinessValidationException("Page size must be between 1 and " + MAX_PAGE_SIZE);
        }

        Sort sort = pageable.getSort();
        if (sort.isUnsorted()) {
            return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), DEFAULT_SORT);
        }

        List<Sort.Order> mappedOrders = sort.stream()
                .map(order -> {
                    String mappedProperty = ALLOWED_SORT_FIELDS.get(order.getProperty());
                    if (mappedProperty == null) {
                        throw new BusinessValidationException("Unsupported sort field: " + order.getProperty());
                    }
                    return new Sort.Order(order.getDirection(), mappedProperty);
                })
                .toList();

        return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), Sort.by(mappedOrders));
    }

    private Long resolveExpectedVersion(String ifMatchHeader, Long bodyVersion) {
        Long headerVersion = parseIfMatchHeader(ifMatchHeader);
        if (bodyVersion != null && bodyVersion < 0) {
            throw new BusinessValidationException("Claim version must not be negative");
        }
        if (headerVersion != null && bodyVersion != null && !headerVersion.equals(bodyVersion)) {
            throw new BusinessValidationException("If-Match version does not match request body version");
        }

        Long expectedVersion = headerVersion != null ? headerVersion : bodyVersion;
        if (expectedVersion == null) {
            throw new BusinessValidationException("Either If-Match header or request version is required to update a claim");
        }
        return expectedVersion;
    }

    private Long parseIfMatchHeader(String ifMatchHeader) {
        if (ifMatchHeader == null) {
            return null;
        }
        String trimmed = ifMatchHeader.trim();
        if (trimmed.isEmpty()) {
            throw new BusinessValidationException("Malformed If-Match header: value must not be blank");
        }
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"") && trimmed.length() >= 2) {
            trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
        }
        if (trimmed.isEmpty()) {
            throw new BusinessValidationException("Malformed If-Match header: " + ifMatchHeader);
        }

        try {
            long parsed = Long.parseLong(trimmed);
            if (parsed < 0) {
                throw new BusinessValidationException("Malformed If-Match header: version must not be negative");
            }
            return parsed;
        } catch (NumberFormatException ex) {
            throw new BusinessValidationException("Malformed If-Match header: " + ifMatchHeader);
        }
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
