package com.ceci.claimsworkbenchapi.claims.service;

import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import com.ceci.claimsworkbenchapi.auth.service.CurrentUserProvider;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimDetailResponse;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimSummaryItemDto;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimUpsertRequest;
import com.ceci.claimsworkbenchapi.claims.dto.DashboardSummaryResponse;
import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.entity.Claimant;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimingAsset;
import com.ceci.claimsworkbenchapi.claims.entity.IncidentType;
import com.ceci.claimsworkbenchapi.claims.entity.InspectionAuthority;
import com.ceci.claimsworkbenchapi.claims.entity.InsuranceTier;
import com.ceci.claimsworkbenchapi.claims.entity.Market;
import com.ceci.claimsworkbenchapi.claims.entity.MarketReference;
import com.ceci.claimsworkbenchapi.claims.entity.Policy;
import com.ceci.claimsworkbenchapi.claims.entity.SettlementType;
import com.ceci.claimsworkbenchapi.claims.mapper.ClaimMapper;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimAggregateProjection;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimRepository;
import com.ceci.claimsworkbenchapi.claims.repository.MarketReferenceRepository;
import com.ceci.claimsworkbenchapi.common.cache.CacheConfig;
import com.ceci.claimsworkbenchapi.common.cache.OwnerScopedCacheEvictor;
import com.ceci.claimsworkbenchapi.common.dto.PagedResponse;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClaimCachingIntegrationTest {

    private static final UUID USER_A_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID USER_B_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void cachesSharedReadsPreservesViewerPermissionsAndEvictsAcrossViewersOnMutation() {
        try (AnnotationConfigApplicationContext context =
                     new AnnotationConfigApplicationContext(CachingTestConfig.class)) {
            ClaimService claimService = context.getBean(ClaimService.class);
            InMemoryClaimBackend backend = context.getBean(InMemoryClaimBackend.class);

            Claim claimA = backend.seedClaim(backend.userA, Market.US, "USD", new BigDecimal("1200.00"));
            Claim claimB = backend.seedClaim(backend.userB, Market.UK, "GBP", new BigDecimal("5000.00"));

            // 1. User A (Contributor) reads detail, summary, and list twice -> backend repository invoked only once each
            authenticateAs(backend.userA);
            ClaimDetailResponse firstDetail = claimService.getClaim(claimA.getId());
            ClaimDetailResponse secondDetail = claimService.getClaim(claimA.getId());
            assertThat(secondDetail).isEqualTo(firstDetail);
            assertThat(firstDetail.editableByCurrentUser()).isTrue();
            assertThat(backend.detailQueries.get()).isEqualTo(1);

            // User A views Admin's claimB as read-only (editableByCurrentUser = false)
            ClaimDetailResponse contribViewingB = claimService.getClaim(claimB.getId());
            assertThat(contribViewingB.editableByCurrentUser()).isFalse();
            assertThat(backend.detailQueries.get()).isEqualTo(2);

            DashboardSummaryResponse summaryA1 = claimService.getDashboardSummary();
            DashboardSummaryResponse summaryA2 = claimService.getDashboardSummary();
            assertThat(summaryA2).isEqualTo(summaryA1);
            assertThat(summaryA1.openEstimatedRepairCosts()).isEqualByComparingTo("6200.00");
            assertThat(backend.summaryQueries.get()).isEqualTo(1);

            PagedResponse<ClaimSummaryItemDto> listA1 = claimService.listClaims(
                    "  Alice ", ClaimStatus.SUBMITTED, null, null, null, PageRequest.of(0, 10)
            );
            PagedResponse<ClaimSummaryItemDto> listA2 = claimService.listClaims(
                    "alice", ClaimStatus.SUBMITTED, null, null, null, PageRequest.of(0, 10)
            );
            assertThat(listA1.totalElements()).isEqualTo(2);
            assertThat(listA2).isEqualTo(listA1);
            assertThat(backend.listQueries.get()).isEqualTo(1);

            // 2. User B (Admin) views claimB with editableByCurrentUser = true (NEVER receives Contributor's false flag!)
            authenticateAs(backend.userB);
            ClaimDetailResponse adminViewingB = claimService.getClaim(claimB.getId());
            assertThat(adminViewingB.editableByCurrentUser()).isTrue();
            assertThat(backend.detailQueries.get()).isEqualTo(3);

            // Admin reuses warm shared summary & list caches seamlessly
            DashboardSummaryResponse summaryB = claimService.getDashboardSummary();
            assertThat(summaryB.openEstimatedRepairCosts()).isEqualByComparingTo("6200.00");
            assertThat(backend.summaryQueries.get()).isEqualTo(1);

            PagedResponse<ClaimSummaryItemDto> listB = claimService.listClaims(
                    null, null, null, null, null, PageRequest.of(0, 10)
            );
            assertThat(listB.totalElements()).isEqualTo(2);
            assertThat(backend.listQueries.get()).isEqualTo(2);

            // Admin also loads Contributor's claimA into Admin's detail cache
            assertThat(claimService.getClaim(claimA.getId()).editableByCurrentUser()).isTrue();
            assertThat(backend.detailQueries.get()).isEqualTo(4);

            // 3. Updating Contributor's claimA evicts BOTH users' detail entries for claimA + shared summary & list
            authenticateAs(backend.userA);
            ClaimDetailResponse updated = claimService.updateClaim(
                    claimA.getId(),
                    request(Market.US, "USD", new BigDecimal("2400.00"), 0L),
                    "\"0\""
            );
            assertThat(updated.version()).isEqualTo(1L);
            assertThat(backend.detailQueries.get()).isEqualTo(5);

            ClaimDetailResponse refreshedDetailA = claimService.getClaim(claimA.getId());
            assertThat(refreshedDetailA.version()).isEqualTo(1L);
            assertThat(refreshedDetailA.estimatedTotalRepairCosts()).isEqualByComparingTo("2400.00");
            assertThat(backend.detailQueries.get()).isEqualTo(6);

            // Admin immediately observes Contributor's updated claimA without stale detail cache!
            authenticateAs(backend.userB);
            ClaimDetailResponse adminSeesUpdatedA = claimService.getClaim(claimA.getId());
            assertThat(adminSeesUpdatedA.version()).isEqualTo(1L);
            assertThat(adminSeesUpdatedA.estimatedTotalRepairCosts()).isEqualByComparingTo("2400.00");
            assertThat(backend.detailQueries.get()).isEqualTo(7);

            DashboardSummaryResponse refreshedSummary = claimService.getDashboardSummary();
            assertThat(refreshedSummary.openEstimatedRepairCosts()).isEqualByComparingTo("7400.00");
            assertThat(backend.summaryQueries.get()).isEqualTo(2);

            // Unrelated claimB stayed warm in Admin's detail cache!
            claimService.getClaim(claimB.getId());
            assertThat(backend.detailQueries.get()).isEqualTo(7);

            // 4. Creating a second claim also evicts shared summary & list caches
            authenticateAs(backend.userA);
            claimService.createClaim(request(Market.US, "USD", new BigDecimal("600.00"), null));
            DashboardSummaryResponse afterCreate = claimService.getDashboardSummary();
            assertThat(afterCreate.totalClaims()).isEqualTo(3L);
            assertThat(afterCreate.openEstimatedRepairCosts()).isEqualByComparingTo("8000.00");
            assertThat(backend.summaryQueries.get()).isEqualTo(3);

            assertThatThrownBy(() -> claimService.getClaim(UUID.randomUUID()))
                    .isInstanceOf(ResourceNotFoundException.class);
        }
    }

    private static ClaimUpsertRequest request(Market market, String currency, BigDecimal cost, Long version) {
        return new ClaimUpsertRequest(
                "Alice Carter",
                "alice@example.com",
                "+1555010101",
                "10 Oak Street",
                null,
                "Austin",
                "78701",
                "ProtectYou Auto",
                InsuranceTier.PLATINUM_TIER,
                market,
                currency,
                ClaimingAsset.CARS,
                IncidentType.ROAD_ACCIDENT,
                InspectionAuthority.POLICE,
                "Austin I-35",
                SettlementType.CASHLESS_GARAGE_REPAIR,
                "Elena Vance",
                "elena@protectyou.insure",
                "Samir Patel",
                "samir@protectyou.insure",
                cost,
                new BigDecimal("50000.00"),
                "Apex Motors",
                "Tom Reed",
                "+1555010202",
                "tom@apexmotors.example",
                "22 Garage Way, Austin",
                version
        );
    }

    private static void authenticateAs(UserAccount user) {
        AuthenticatedUser principal = new AuthenticatedUser(
                user.getId(),
                user.getName(),
                user.getEmail(),
                user.getRole(),
                null
        );
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of())
        );
    }

    @Configuration
    @Import({
            CacheConfig.class,
            OwnerScopedCacheEvictor.class,
            ClaimReadCacheService.class,
            ClaimService.class,
            ClaimMapper.class,
            CurrentUserProvider.class
    })
    static class CachingTestConfig {

        @Bean
        SimpleMeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }

        @Bean
        InMemoryClaimBackend backend() {
            return new InMemoryClaimBackend();
        }

        @Bean
        ClaimRepository claimRepository(InMemoryClaimBackend backend) {
            return backend.claimRepository();
        }

        @Bean
        UserAccountRepository userAccountRepository(InMemoryClaimBackend backend) {
            return backend.userAccountRepository();
        }

        @Bean
        MarketReferenceRepository marketReferenceRepository(InMemoryClaimBackend backend) {
            return backend.marketReferenceRepository();
        }
    }

    static final class InMemoryClaimBackend {
        final UserAccount userA = UserAccount.builder()
                .id(USER_A_ID)
                .name("Maya Lin")
                .email("contributor@protectyou.insure")
                .passwordHash("hash")
                .role(UserRole.CONTRIBUTOR)
                .build();
        final UserAccount userB = UserAccount.builder()
                .id(USER_B_ID)
                .name("Aarav Mehta")
                .email("admin@protectyou.insure")
                .passwordHash("hash")
                .role(UserRole.ADMIN)
                .build();
        final Map<UUID, Claim> claims = new ConcurrentHashMap<>();
        final AtomicInteger detailQueries = new AtomicInteger(0);
        final AtomicInteger summaryQueries = new AtomicInteger(0);
        final AtomicInteger listQueries = new AtomicInteger(0);

        Claim seedClaim(UserAccount owner, Market market, String currency, BigDecimal cost) {
            Instant now = Instant.now();
            Claim claim = Claim.builder()
                    .id(UUID.randomUUID())
                    .ownerUser(owner)
                    .claimant(Claimant.builder()
                            .id(UUID.randomUUID())
                            .name("Alice Carter")
                            .email("alice@example.com")
                            .contactNumber("+1555010101")
                            .addressLine1("10 Oak Street")
                            .city("Austin")
                            .pinCode("78701")
                            .createdAt(now)
                            .updatedAt(now)
                            .build())
                    .policy(Policy.builder()
                            .id(UUID.randomUUID())
                            .insuranceName("ProtectYou Auto")
                            .insuranceType(InsuranceTier.PLATINUM_TIER)
                            .market(market)
                            .currency(currency)
                            .totalInsuredSum(new BigDecimal("50000.00"))
                            .createdAt(now)
                            .updatedAt(now)
                            .build())
                    .claimingAsset(ClaimingAsset.CARS)
                    .incidentType(IncidentType.ROAD_ACCIDENT)
                    .incidentInspectionAuthority(InspectionAuthority.POLICE)
                    .incidentLocation("Austin I-35")
                    .settlementType(SettlementType.CASHLESS_GARAGE_REPAIR)
                    .directorName("Elena Vance")
                    .directorEmail("elena@protectyou.insure")
                    .claimAdjusterName("Samir Patel")
                    .claimAdjusterEmail("samir@protectyou.insure")
                    .estimatedTotalRepairCosts(cost)
                    .totalInsuredSum(new BigDecimal("50000.00"))
                    .partnerRepairCompany("Apex Motors")
                    .repairContactName("Tom Reed")
                    .repairContactNumber("+1555010202")
                    .repairContactEmail("tom@apexmotors.example")
                    .repairCompanyFullAddress("22 Garage Way, Austin")
                    .status(ClaimStatus.SUBMITTED)
                    .version(0L)
                    .createdAt(now)
                    .updatedAt(now)
                    .build();
            claims.put(claim.getId(), claim);
            return claim;
        }

        private static <T> T proxy(Class<T> iface, java.lang.reflect.InvocationHandler handler) {
            return iface.cast(Proxy.newProxyInstance(
                    iface.getClassLoader(),
                    new Class<?>[]{iface},
                    (proxy, method, args) -> {
                        if (method.getDeclaringClass() == Object.class) {
                            return switch (method.getName()) {
                                case "hashCode" -> System.identityHashCode(proxy);
                                case "equals" -> proxy == args[0];
                                case "toString" -> "Stub" + iface.getSimpleName();
                                default -> null;
                            };
                        }
                        return handler.invoke(proxy, method, args);
                    }
            ));
        }

        ClaimRepository claimRepository() {
            return proxy(ClaimRepository.class, (proxy, method, args) -> switch (method.getName()) {
                        case "findWithDetailsById" -> {
                            detailQueries.incrementAndGet();
                            yield Optional.ofNullable(claims.get((UUID) args[0]));
                        }
                        case "findWithDetailsByIdAndOwnerUserId" -> {
                            detailQueries.incrementAndGet();
                            UUID claimId = (UUID) args[0];
                            UUID ownerId = (UUID) args[1];
                            yield Optional.ofNullable(claims.get(claimId))
                                    .filter(c -> Objects.equals(c.getOwnerUser().getId(), ownerId));
                        }
                        case "saveAndFlush" -> {
                            Claim c = (Claim) args[0];
                            if (c.getId() == null) {
                                c.setId(UUID.randomUUID());
                                c.setVersion(0L);
                                c.setCreatedAt(Instant.now());
                                c.setUpdatedAt(Instant.now());
                            } else {
                                c.setVersion(c.getVersion() + 1L);
                            }
                            claims.put(c.getId(), c);
                            yield c;
                        }
                        case "aggregateSummaryAll" -> {
                            summaryQueries.incrementAndGet();
                            yield claims.values().stream()
                                    .map(c -> (ClaimAggregateProjection) new ClaimAggregateProjection() {
                                        @Override
                                        public ClaimStatus getStatus() {
                                            return c.getStatus();
                                        }

                                        @Override
                                        public Market getMarket() {
                                            return c.getPolicy().getMarket();
                                        }

                                        @Override
                                        public String getCurrency() {
                                            return c.getPolicy().getCurrency();
                                        }

                                        @Override
                                        public long getClaimCount() {
                                            return 1L;
                                        }

                                        @Override
                                        public BigDecimal getRepairSum() {
                                            return c.getEstimatedTotalRepairCosts();
                                        }

                                        @Override
                                        public BigDecimal getInsuredSum() {
                                            return c.getTotalInsuredSum();
                                        }
                                    })
                                    .toList();
                        }
                        case "aggregateSummaryByOwnerUserId" -> {
                            summaryQueries.incrementAndGet();
                            UUID ownerId = (UUID) args[0];
                            yield claims.values().stream()
                                    .filter(c -> Objects.equals(c.getOwnerUser().getId(), ownerId))
                                    .map(c -> (ClaimAggregateProjection) new ClaimAggregateProjection() {
                                        @Override
                                        public ClaimStatus getStatus() {
                                            return c.getStatus();
                                        }

                                        @Override
                                        public Market getMarket() {
                                            return c.getPolicy().getMarket();
                                        }

                                        @Override
                                        public String getCurrency() {
                                            return c.getPolicy().getCurrency();
                                        }

                                        @Override
                                        public long getClaimCount() {
                                            return 1L;
                                        }

                                        @Override
                                        public BigDecimal getRepairSum() {
                                            return c.getEstimatedTotalRepairCosts();
                                        }

                                        @Override
                                        public BigDecimal getInsuredSum() {
                                            return c.getTotalInsuredSum();
                                        }
                                    })
                                    .toList();
                        }
                        case "findAll" -> {
                            listQueries.incrementAndGet();
                            Pageable pageable = (Pageable) args[1];
                            List<Claim> matching = List.copyOf(claims.values());
                            yield new PageImpl<>(matching, pageable, matching.size());
                        }
                        default -> throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                    }
            );
        }

        UserAccountRepository userAccountRepository() {
            return proxy(UserAccountRepository.class, (proxy, method, args) -> {
                if ("findById".equals(method.getName())) {
                    UUID id = (UUID) args[0];
                    if (USER_A_ID.equals(id)) return Optional.of(userA);
                    if (USER_B_ID.equals(id)) return Optional.of(userB);
                    return Optional.empty();
                }
                throw new UnsupportedOperationException("Unexpected call: " + method.getName());
            });
        }

        MarketReferenceRepository marketReferenceRepository() {
            return proxy(MarketReferenceRepository.class, (proxy, method, args) -> {
                if ("findById".equals(method.getName())) {
                    Market market = Market.valueOf((String) args[0]);
                    return Optional.of(MarketReference.builder()
                            .code(market.name())
                            .name(market.getDisplayName())
                            .region(market.name())
                            .currencyCode(market.getCurrencyCode())
                            .active(true)
                            .build());
                }
                throw new UnsupportedOperationException("Unexpected call: " + method.getName());
            });
        }
    }
}
