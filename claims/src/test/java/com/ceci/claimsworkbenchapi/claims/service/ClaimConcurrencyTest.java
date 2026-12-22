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
import com.ceci.claimsworkbenchapi.common.exception.ConflictException;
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
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class ClaimConcurrencyTest {

    private static final UUID USER_A_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID USER_B_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void concurrentStaleEtagUpdatesAllowOnlySingleWinnerAndReturn409ForAllOthers() throws Exception {
        ConcurrentClaimStore store = new ConcurrentClaimStore();
        ClaimService claimService = new ClaimService(
                store.claimRepository(),
                store.userAccountRepository(),
                store.marketReferenceRepository(),
                new ClaimMapper(),
                new CurrentUserProvider(),
                event -> {
                }
        );

        Claim seeded = store.seedClaim(store.userA, Market.US, "USD", new BigDecimal("1000.00"));
        int threads = 8;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger winners = new AtomicInteger(0);
        AtomicInteger conflicts = new AtomicInteger(0);
        List<Throwable> unexpectedErrors = new ArrayList<>();

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final int workerIndex = i;
                futures.add(pool.submit(() -> {
                    authenticateAs(store.userA);
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    try {
                        ClaimDetailResponse updated = claimService.updateClaim(
                                seeded.getId(),
                                sampleRequest(Market.US, "USD", new BigDecimal(1200 + workerIndex), 0L),
                                "\"0\""
                        );
                        assertThat(updated.version()).isEqualTo(1L);
                        winners.incrementAndGet();
                    } catch (ConflictException ex) {
                        conflicts.incrementAndGet();
                    } catch (Throwable t) {
                        synchronized (unexpectedErrors) {
                            unexpectedErrors.add(t);
                        }
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                    return null;
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }

            assertThat(unexpectedErrors).isEmpty();
            assertThat(winners.get()).isEqualTo(1);
            assertThat(conflicts.get()).isEqualTo(threads - 1);
            assertThat(store.snapshot(seeded.getId()).getVersion()).isEqualTo(1L);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentCachedReadsAndMutationsAcrossTwoOwnersNeverLeakOrStaleState() throws Exception {
        try (AnnotationConfigApplicationContext context =
                     new AnnotationConfigApplicationContext(ConcurrentCacheConfig.class)) {
            ClaimService claimService = context.getBean(ClaimService.class);
            ConcurrentClaimStore store = context.getBean(ConcurrentClaimStore.class);

            Claim claimA = store.seedClaim(store.userA, Market.US, "USD", new BigDecimal("1000.00"));
            Claim claimB = store.seedClaim(store.userB, Market.UK, "GBP", new BigDecimal("5000.00"));

            int threads = 8;
            int iterationsPerThread = 15;
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch start = new CountDownLatch(1);
            List<Throwable> errors = new ArrayList<>();

            ExecutorService pool = Executors.newFixedThreadPool(threads);
            try {
                List<Future<?>> futures = new ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    final boolean isUserA = (t % 2 == 0);
                    final boolean isWriter = (t < 2);
                    futures.add(pool.submit(() -> {
                        UserAccount actor = isUserA ? store.userA : store.userB;
                        Market expectedMarket = isUserA ? Market.US : Market.UK;
                        String expectedCurrency = isUserA ? "USD" : "GBP";
                        UUID ownClaimId = isUserA ? claimA.getId() : claimB.getId();

                        authenticateAs(actor);
                        ready.countDown();
                        try {
                            assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                            for (int i = 0; i < iterationsPerThread; i++) {
                                if (isWriter && i % 5 == 0) {
                                    ClaimDetailResponse current = claimService.getClaim(ownClaimId);
                                    try {
                                        claimService.updateClaim(
                                                ownClaimId,
                                                sampleRequest(
                                                        expectedMarket,
                                                        expectedCurrency,
                                                        new BigDecimal(isUserA ? 1100 + i : 5100 + i),
                                                        current.version()
                                                ),
                                                null
                                        );
                                    } catch (ConflictException ignored) {
                                        // Valid optimistic conflict if another writer raced
                                    }
                                }
                                ClaimDetailResponse detail = claimService.getClaim(ownClaimId);
                                assertThat(detail.ownerUserId()).isEqualTo(actor.getId());
                                assertThat(detail.currency()).isEqualTo(expectedCurrency);
                                assertThat(detail.editableByCurrentUser()).isTrue();

                                UUID otherClaimId = isUserA ? claimB.getId() : claimA.getId();
                                ClaimDetailResponse otherDetail = claimService.getClaim(otherClaimId);
                                assertThat(otherDetail.editableByCurrentUser()).isEqualTo(!isUserA);

                                PagedResponse<ClaimSummaryItemDto> list = claimService.listClaims(
                                        null, null, null, null, null, PageRequest.of(0, 20)
                                );
                                assertThat(list.content()).hasSize(2);

                                DashboardSummaryResponse summary = claimService.getDashboardSummary();
                                assertThat(summary.totalClaims()).isEqualTo(2L);
                                assertThat(summary.marketExposures()).hasSize(2);
                            }
                        } catch (Throwable ex) {
                            synchronized (errors) {
                                errors.add(ex);
                            }
                        } finally {
                            SecurityContextHolder.clearContext();
                        }
                        return null;
                    }));
                }

                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
                start.countDown();
                for (Future<?> future : futures) {
                    future.get(15, TimeUnit.SECONDS);
                }

                assertThat(errors).isEmpty();

                authenticateAs(store.userA);
                assertThat(claimService.getClaim(claimA.getId()).currency()).isEqualTo("USD");
                assertThat(claimService.getClaim(claimA.getId()).version())
                        .isEqualTo(store.snapshot(claimA.getId()).getVersion());

                authenticateAs(store.userB);
                assertThat(claimService.getClaim(claimB.getId()).currency()).isEqualTo("GBP");
                assertThat(claimService.getClaim(claimB.getId()).version())
                        .isEqualTo(store.snapshot(claimB.getId()).getVersion());
            } finally {
                pool.shutdownNow();
            }
        }
    }

    private static ClaimUpsertRequest sampleRequest(Market market, String currency, BigDecimal cost, Long version) {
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

    private static void authenticateAs(UserAccount account) {
        AuthenticatedUser principal = new AuthenticatedUser(
                account.getId(),
                account.getName(),
                account.getEmail(),
                account.getRole(),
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
    static class ConcurrentCacheConfig {

        @Bean
        SimpleMeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }

        @Bean
        ConcurrentClaimStore store() {
            return new ConcurrentClaimStore();
        }

        @Bean
        ClaimRepository claimRepository(ConcurrentClaimStore store) {
            return store.claimRepository();
        }

        @Bean
        UserAccountRepository userAccountRepository(ConcurrentClaimStore store) {
            return store.userAccountRepository();
        }

        @Bean
        MarketReferenceRepository marketReferenceRepository(ConcurrentClaimStore store) {
            return store.marketReferenceRepository();
        }
    }

    static final class ConcurrentClaimStore {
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
        private final Map<UUID, Claim> persisted = new ConcurrentHashMap<>();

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
            persisted.put(claim.getId(), copyClaim(claim));
            return copyClaim(claim);
        }

        synchronized Claim snapshot(UUID id) {
            return copyClaim(persisted.get(id));
        }

        private synchronized Optional<Claim> findOwnedSnapshot(UUID claimId, UUID ownerId) {
            Claim found = persisted.get(claimId);
            if (found != null && Objects.equals(found.getOwnerUser().getId(), ownerId)) {
                return Optional.of(copyClaim(found));
            }
            return Optional.empty();
        }

        private synchronized Claim saveAtomic(Claim incoming) {
            if (incoming.getId() == null) {
                incoming.setId(UUID.randomUUID());
                incoming.setVersion(0L);
                incoming.setCreatedAt(Instant.now());
                incoming.setUpdatedAt(Instant.now());
                Claim stored = copyClaim(incoming);
                persisted.put(stored.getId(), stored);
                return copyClaim(stored);
            }
            Claim current = persisted.get(incoming.getId());
            if (current != null && !Objects.equals(current.getVersion(), incoming.getVersion())) {
                throw new ObjectOptimisticLockingFailureException(Claim.class, incoming.getId());
            }
            Claim updated = copyClaim(incoming);
            updated.setVersion(current == null ? 0L : current.getVersion() + 1L);
            persisted.put(updated.getId(), updated);
            return copyClaim(updated);
        }

        private synchronized List<Claim> findOwnedListSnapshots(UUID ownerId) {
            return persisted.values().stream()
                    .filter(c -> Objects.equals(c.getOwnerUser().getId(), ownerId))
                    .map(ConcurrentClaimStore::copyClaim)
                    .toList();
        }

        private synchronized Optional<Claim> findSnapshotById(UUID claimId) {
            return Optional.ofNullable(persisted.get(claimId)).map(ConcurrentClaimStore::copyClaim);
        }

        private synchronized List<Claim> findAllSnapshots() {
            return persisted.values().stream()
                    .map(ConcurrentClaimStore::copyClaim)
                    .toList();
        }

        ClaimRepository claimRepository() {
            return proxy(ClaimRepository.class, (proxy, method, args) -> switch (method.getName()) {
                case "findWithDetailsById" -> findSnapshotById((UUID) args[0]);
                case "findWithDetailsByIdAndOwnerUserId" ->
                        findOwnedSnapshot((UUID) args[0], (UUID) args[1]);
                case "saveAndFlush" -> saveAtomic((Claim) args[0]);
                case "aggregateSummaryAll" -> findAllSnapshots().stream()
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
                case "aggregateSummaryByOwnerUserId" -> findOwnedListSnapshots((UUID) args[0]).stream()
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
                case "findAll" -> {
                    Pageable pageable = (Pageable) args[1];
                    List<Claim> all = findAllSnapshots();
                    yield new PageImpl<>(all, pageable, all.size());
                }
                default -> throw new UnsupportedOperationException("Unexpected call: " + method.getName());
            });
        }

        UserAccountRepository userAccountRepository() {
            return proxy(UserAccountRepository.class, (proxy, method, args) -> {
                if ("findById".equals(method.getName())) {
                    UUID uid = (UUID) args[0];
                    if (USER_A_ID.equals(uid)) return Optional.of(userA);
                    if (USER_B_ID.equals(uid)) return Optional.of(userB);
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

        private static <T> T proxy(Class<T> iface, InvocationHandler handler) {
            return iface.cast(Proxy.newProxyInstance(
                    iface.getClassLoader(),
                    new Class<?>[]{iface},
                    (proxy, method, args) -> {
                        if (method.getDeclaringClass() == Object.class) {
                            return switch (method.getName()) {
                                case "hashCode" -> System.identityHashCode(proxy);
                                case "equals" -> proxy == args[0];
                                case "toString" -> "ConcurrentStub" + iface.getSimpleName();
                                default -> null;
                            };
                        }
                        return handler.invoke(proxy, method, args);
                    }
            ));
        }

        private static Claim copyClaim(Claim source) {
            Claimant c = source.getClaimant();
            Policy p = source.getPolicy();
            return Claim.builder()
                    .id(source.getId())
                    .ownerUser(source.getOwnerUser())
                    .claimant(Claimant.builder()
                            .id(c.getId())
                            .name(c.getName())
                            .email(c.getEmail())
                            .contactNumber(c.getContactNumber())
                            .addressLine1(c.getAddressLine1())
                            .addressLine2(c.getAddressLine2())
                            .city(c.getCity())
                            .pinCode(c.getPinCode())
                            .createdAt(c.getCreatedAt())
                            .updatedAt(c.getUpdatedAt())
                            .build())
                    .policy(Policy.builder()
                            .id(p.getId())
                            .insuranceName(p.getInsuranceName())
                            .insuranceType(p.getInsuranceType())
                            .market(p.getMarket())
                            .currency(p.getCurrency())
                            .totalInsuredSum(p.getTotalInsuredSum())
                            .createdAt(p.getCreatedAt())
                            .updatedAt(p.getUpdatedAt())
                            .build())
                    .claimingAsset(source.getClaimingAsset())
                    .incidentType(source.getIncidentType())
                    .incidentInspectionAuthority(source.getIncidentInspectionAuthority())
                    .incidentLocation(source.getIncidentLocation())
                    .settlementType(source.getSettlementType())
                    .directorName(source.getDirectorName())
                    .directorEmail(source.getDirectorEmail())
                    .claimAdjusterName(source.getClaimAdjusterName())
                    .claimAdjusterEmail(source.getClaimAdjusterEmail())
                    .estimatedTotalRepairCosts(source.getEstimatedTotalRepairCosts())
                    .totalInsuredSum(source.getTotalInsuredSum())
                    .partnerRepairCompany(source.getPartnerRepairCompany())
                    .repairContactName(source.getRepairContactName())
                    .repairContactNumber(source.getRepairContactNumber())
                    .repairContactEmail(source.getRepairContactEmail())
                    .repairCompanyFullAddress(source.getRepairCompanyFullAddress())
                    .status(source.getStatus())
                    .rejectionComment(source.getRejectionComment())
                    .denialReason(source.getDenialReason())
                    .version(source.getVersion())
                    .createdAt(source.getCreatedAt())
                    .updatedAt(source.getUpdatedAt())
                    .build();
        }
    }
}
