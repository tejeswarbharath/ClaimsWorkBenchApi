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
import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.entity.Claimant;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimingAsset;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.entity.Market;
import com.ceci.claimsworkbenchapi.claims.entity.MarketReference;
import com.ceci.claimsworkbenchapi.claims.entity.Policy;
import com.ceci.claimsworkbenchapi.claims.mapper.ClaimMapper;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimRepository;
import com.ceci.claimsworkbenchapi.claims.repository.MarketReferenceRepository;
import com.ceci.claimsworkbenchapi.common.cache.OwnerClaimListCacheKey;
import com.ceci.claimsworkbenchapi.common.cache.OwnerScopedCacheEvictor;
import com.ceci.claimsworkbenchapi.common.cache.OwnerScopedCacheKey;
import com.ceci.claimsworkbenchapi.common.dto.PagedResponse;
import com.ceci.claimsworkbenchapi.common.exception.BusinessValidationException;
import com.ceci.claimsworkbenchapi.common.exception.ConflictException;
import com.ceci.claimsworkbenchapi.common.exception.ForbiddenOperationException;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import com.ceci.claimsworkbenchapi.common.exception.UnauthorizedException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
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
    private final ClaimReadCacheService claimReadCacheService;
    private final OwnerScopedCacheEvictor cacheEvictor;

    @Autowired
    public ClaimService(
            ClaimRepository claimRepository,
            UserAccountRepository userAccountRepository,
            MarketReferenceRepository marketReferenceRepository,
            ClaimMapper claimMapper,
            CurrentUserProvider currentUserProvider,
            ApplicationEventPublisher applicationEventPublisher,
            ObjectProvider<ClaimReadCacheService> claimReadCacheServiceProvider,
            ObjectProvider<OwnerScopedCacheEvictor> cacheEvictorProvider
    ) {
        this(
                claimRepository,
                userAccountRepository,
                marketReferenceRepository,
                claimMapper,
                currentUserProvider,
                applicationEventPublisher,
                claimReadCacheServiceProvider.getIfAvailable(
                        () -> new ClaimReadCacheService(claimRepository, claimMapper)
                ),
                cacheEvictorProvider.getIfAvailable(
                        () -> new OwnerScopedCacheEvictor(null, new SimpleMeterRegistry())
                )
        );
    }

    public ClaimService(
            ClaimRepository claimRepository,
            UserAccountRepository userAccountRepository,
            MarketReferenceRepository marketReferenceRepository,
            ClaimMapper claimMapper,
            CurrentUserProvider currentUserProvider,
            ApplicationEventPublisher applicationEventPublisher
    ) {
        this(
                claimRepository,
                userAccountRepository,
                marketReferenceRepository,
                claimMapper,
                currentUserProvider,
                applicationEventPublisher,
                new ClaimReadCacheService(claimRepository, claimMapper),
                new OwnerScopedCacheEvictor(null, new SimpleMeterRegistry())
        );
    }

    public ClaimService(
            ClaimRepository claimRepository,
            UserAccountRepository userAccountRepository,
            MarketReferenceRepository marketReferenceRepository,
            ClaimMapper claimMapper,
            CurrentUserProvider currentUserProvider,
            ApplicationEventPublisher applicationEventPublisher,
            ClaimReadCacheService claimReadCacheService,
            OwnerScopedCacheEvictor cacheEvictor
    ) {
        this.claimRepository = Objects.requireNonNull(claimRepository);
        this.userAccountRepository = Objects.requireNonNull(userAccountRepository);
        this.marketReferenceRepository = Objects.requireNonNull(marketReferenceRepository);
        this.claimMapper = Objects.requireNonNull(claimMapper);
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider);
        this.applicationEventPublisher = Objects.requireNonNull(applicationEventPublisher);
        this.claimReadCacheService = Objects.requireNonNull(claimReadCacheService);
        this.cacheEvictor = Objects.requireNonNull(cacheEvictor);
    }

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
        evictAfterCommit(currentUser.id(), saved.getId());

        return claimMapper.toDetailResponse(saved, currentUser);
    }

    @Transactional(readOnly = true)
    public ClaimDetailResponse getClaim(UUID claimId) {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        return claimReadCacheService.getClaimDetail(currentUser, claimId);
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

        OwnerClaimListCacheKey cacheKey = new OwnerClaimListCacheKey(
                OwnerScopedCacheKey.SHARED_WORKBENCH_ID,
                search,
                status != null ? status.name() : null,
                market != null ? market.name() : null,
                asset != null ? asset.name() : null,
                adjuster,
                sanitizedPageable.getPageNumber(),
                sanitizedPageable.getPageSize(),
                sanitizedPageable.getSort().toString()
        );
        return claimReadCacheService.listClaims(
                cacheKey,
                search,
                status,
                market,
                asset,
                adjuster,
                sanitizedPageable
        );
    }

    @Transactional(readOnly = true)
    public DashboardSummaryResponse getDashboardSummary() {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        return claimReadCacheService.getDashboardSummary(currentUser);
    }

    @Transactional
    public ClaimDetailResponse updateClaim(UUID claimId, ClaimUpsertRequest request, String ifMatchHeader) {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        Claim claim = findExistingClaim(claimId);

        if (!claimMapper.canEdit(claim, currentUser)) {
            throw new ForbiddenOperationException(
                    "Contributors can only edit their own claims while status is SUBMITTED"
            );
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
            evictAfterCommit(currentUser.id(), saved.getId());
            return claimMapper.toDetailResponse(saved, currentUser);
        } catch (ObjectOptimisticLockingFailureException ex) {
            throw new ConflictException("Claim was modified concurrently; reload and retry");
        }
    }

    private void evictAfterCommit(UUID ownerUserId, UUID claimId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cacheEvictor.evictOnWorkbenchClaimMutation(claimId);
                }
            });
            return;
        }
        cacheEvictor.evictOnWorkbenchClaimMutation(claimId);
    }

    private Claim findExistingClaim(UUID claimId) {
        return claimRepository.findWithDetailsById(claimId)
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
}
