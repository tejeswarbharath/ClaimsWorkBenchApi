package com.ceci.claimsworkbenchapi.workflow.service;

import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import com.ceci.claimsworkbenchapi.auth.service.CurrentUserProvider;
import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.entity.Claimant;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimingAsset;
import com.ceci.claimsworkbenchapi.claims.entity.IncidentType;
import com.ceci.claimsworkbenchapi.claims.entity.InspectionAuthority;
import com.ceci.claimsworkbenchapi.claims.entity.InsuranceTier;
import com.ceci.claimsworkbenchapi.claims.entity.Market;
import com.ceci.claimsworkbenchapi.claims.entity.Policy;
import com.ceci.claimsworkbenchapi.claims.entity.SettlementType;
import com.ceci.claimsworkbenchapi.claims.mapper.ClaimMapper;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimRepository;
import com.ceci.claimsworkbenchapi.common.cache.CacheConfig;
import com.ceci.claimsworkbenchapi.common.cache.CacheNames;
import com.ceci.claimsworkbenchapi.common.cache.OwnerClaimCacheKey;
import com.ceci.claimsworkbenchapi.common.cache.OwnerScopedCacheEvictor;
import com.ceci.claimsworkbenchapi.common.cache.OwnerScopedCacheKey;
import com.ceci.claimsworkbenchapi.common.cache.OwnerSummaryCacheKey;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import com.ceci.claimsworkbenchapi.documents.entity.ClaimDocument;
import com.ceci.claimsworkbenchapi.documents.repository.ClaimDocumentRepository;
import com.ceci.claimsworkbenchapi.notifications.service.ClaimNotificationPort;
import com.ceci.claimsworkbenchapi.workflow.dto.ClaimEventResponse;
import com.ceci.claimsworkbenchapi.workflow.dto.ClaimWorkflowActionRequest;
import com.ceci.claimsworkbenchapi.workflow.dto.WorkflowActionType;
import com.ceci.claimsworkbenchapi.workflow.entity.ClaimEvent;
import com.ceci.claimsworkbenchapi.workflow.mapper.ClaimWorkflowMapper;
import com.ceci.claimsworkbenchapi.workflow.repository.ClaimEventRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClaimWorkflowCachingTest {

    private static final UUID OWNER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void cachesWorkflowEventsIsolatesUsersAndEvictsClaimSummaryAndAuditOnTransition() {
        try (AnnotationConfigApplicationContext context =
                     new AnnotationConfigApplicationContext(WorkflowCacheConfig.class)) {
            ClaimWorkflowService workflowService = context.getBean(ClaimWorkflowService.class);
            CacheManager cacheManager = context.getBean(CacheManager.class);
            InMemoryWorkflowBackend backend = context.getBean(InMemoryWorkflowBackend.class);

            authenticateAs(backend.owner);
            assertThat(workflowService.listClaimEvents(backend.claim.getId())).isEmpty();
            assertThat(workflowService.listClaimEvents(backend.claim.getId())).isEmpty();
            assertThat(backend.eventQueries.get()).isEqualTo(1);

            // Mutual visibility lets Admin view Contributor's timeline cleanly; missing claim still throws 404
            authenticateAs(backend.other);
            assertThat(workflowService.listClaimEvents(backend.claim.getId())).isEmpty();
            assertThat(backend.eventQueries.get()).isEqualTo(2);
            assertThatThrownBy(() -> workflowService.listClaimEvents(UUID.randomUUID()))
                    .isInstanceOf(ResourceNotFoundException.class);

            // Pre-populate stale caches for both owner and Admin plus shared workbench summary
            cacheManager.getCache(CacheNames.CLAIMS_DETAIL)
                    .put(new OwnerClaimCacheKey(OWNER_ID, backend.claim.getId()), "stale-owner-detail");
            cacheManager.getCache(CacheNames.CLAIMS_DETAIL)
                    .put(new OwnerClaimCacheKey(OTHER_ID, backend.claim.getId()), "stale-admin-detail");
            cacheManager.getCache(CacheNames.CLAIMS_SUMMARY)
                    .put(new OwnerSummaryCacheKey(OwnerScopedCacheKey.SHARED_WORKBENCH_ID), "stale-summary");

            authenticateAs(backend.owner);
            workflowService.executeAction(
                    backend.claim.getId(),
                    new ClaimWorkflowActionRequest(WorkflowActionType.SUBMIT_TO_DIRECTOR, "Ready", 0L),
                    null
            );

            assertThat(cacheManager.getCache(CacheNames.CLAIMS_DETAIL)
                    .get(new OwnerClaimCacheKey(OWNER_ID, backend.claim.getId()))).isNull();
            assertThat(cacheManager.getCache(CacheNames.CLAIMS_DETAIL)
                    .get(new OwnerClaimCacheKey(OTHER_ID, backend.claim.getId()))).isNull();
            assertThat(cacheManager.getCache(CacheNames.CLAIMS_SUMMARY)
                    .get(new OwnerSummaryCacheKey(OwnerScopedCacheKey.SHARED_WORKBENCH_ID))).isNull();

            List<ClaimEventResponse> updatedEvents = workflowService.listClaimEvents(backend.claim.getId());
            assertThat(updatedEvents).hasSize(1);
            assertThat(updatedEvents.getFirst().toStatus()).isEqualTo(ClaimStatus.PENDING_DIRECTOR_APPROVAL);
            assertThat(backend.eventQueries.get()).isEqualTo(3);

            authenticateAs(backend.other);
            assertThat(workflowService.listClaimEvents(backend.claim.getId())).hasSize(1);
            assertThat(backend.eventQueries.get()).isEqualTo(4);
        }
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
            WorkflowReadCacheService.class,
            ClaimWorkflowService.class,
            ClaimWorkflowMapper.class,
            ClaimMapper.class,
            CurrentUserProvider.class
    })
    static class WorkflowCacheConfig {

        @Bean
        SimpleMeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }

        @Bean
        InMemoryWorkflowBackend backend() {
            return new InMemoryWorkflowBackend();
        }

        @Bean
        ClaimRepository claimRepository(InMemoryWorkflowBackend backend) {
            return backend.claimRepository();
        }

        @Bean
        ClaimEventRepository claimEventRepository(InMemoryWorkflowBackend backend) {
            return backend.claimEventRepository();
        }

        @Bean
        ClaimDocumentRepository claimDocumentRepository(InMemoryWorkflowBackend backend) {
            ClaimDocument seedDoc = ClaimDocument.builder()
                    .id(UUID.randomUUID())
                    .claim(backend.claim)
                    .fileName("police-report.pdf")
                    .contentType("application/pdf")
                    .sizeBytes(512L)
                    .storageUri("gs://protectyou-claims-documents/claims/" + backend.claim.getId() + "/police-report.pdf")
                    .consoleUrl("https://console.cloud.google.com/storage/browser/_details/protectyou-claims-documents")
                    .uploadedByUser(backend.owner)
                    .uploadedAt(Instant.now())
                    .build();
            return InMemoryWorkflowBackend.proxy(ClaimDocumentRepository.class, (proxy, method, args) -> List.of(seedDoc));
        }

        @Bean
        UserAccountRepository userAccountRepository(InMemoryWorkflowBackend backend) {
            return backend.userAccountRepository();
        }

        @Bean
        ClaimNotificationPort claimNotificationPort() {
            return event -> {
            };
        }
    }

    static final class InMemoryWorkflowBackend {
        final UserAccount owner = UserAccount.builder()
                .id(OWNER_ID)
                .name("Maya Lin")
                .email("contributor@protectyou.insure")
                .passwordHash("hash")
                .role(UserRole.CONTRIBUTOR)
                .build();
        final UserAccount other = UserAccount.builder()
                .id(OTHER_ID)
                .name("Aarav Mehta")
                .email("admin@protectyou.insure")
                .passwordHash("hash")
                .role(UserRole.ADMIN)
                .build();
        final Claim claim = buildClaim(owner);
        final List<ClaimEvent> events = new CopyOnWriteArrayList<>();
        final AtomicInteger eventQueries = new AtomicInteger(0);

        private static Claim buildClaim(UserAccount owner) {
            Instant now = Instant.now();
            return Claim.builder()
                    .id(UUID.randomUUID())
                    .ownerUser(owner)
                    .claimant(Claimant.builder()
                            .id(UUID.randomUUID())
                            .name("Alex")
                            .email("alex@example.com")
                            .contactNumber("+15550101")
                            .addressLine1("1 Main")
                            .city("Austin")
                            .pinCode("78701")
                            .createdAt(now)
                            .updatedAt(now)
                            .build())
                    .policy(Policy.builder()
                            .id(UUID.randomUUID())
                            .insuranceName("ProtectYou Auto")
                            .insuranceType(InsuranceTier.GOLD_TIER)
                            .market(Market.US)
                            .currency("USD")
                            .totalInsuredSum(new BigDecimal("25000.00"))
                            .createdAt(now)
                            .updatedAt(now)
                            .build())
                    .claimingAsset(ClaimingAsset.CARS)
                    .incidentType(IncidentType.ROAD_ACCIDENT)
                    .incidentInspectionAuthority(InspectionAuthority.POLICE)
                    .incidentLocation("I-35")
                    .settlementType(SettlementType.CASHLESS_GARAGE_REPAIR)
                    .directorName("Elena Director")
                    .directorEmail("director@protectyou.insure")
                    .claimAdjusterName("Jordan Adjuster")
                    .claimAdjusterEmail("adjuster@protectyou.insure")
                    .estimatedTotalRepairCosts(new BigDecimal("4000.00"))
                    .totalInsuredSum(new BigDecimal("25000.00"))
                    .partnerRepairCompany("Apex Auto")
                    .repairContactName("Sam")
                    .repairContactNumber("+15550102")
                    .repairContactEmail("sam@apex.example")
                    .repairCompanyFullAddress("10 Garage St")
                    .status(ClaimStatus.SUBMITTED)
                    .version(0L)
                    .createdAt(now)
                    .updatedAt(now)
                    .build();
        }

        static <T> T proxy(Class<T> iface, java.lang.reflect.InvocationHandler handler) {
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
                            UUID cid = (UUID) args[0];
                            yield claim.getId().equals(cid) ? Optional.of(claim) : Optional.empty();
                        }
                        case "findWithDetailsByIdAndOwnerUserId" -> {
                            UUID cid = (UUID) args[0];
                            UUID oid = (UUID) args[1];
                            yield (claim.getId().equals(cid) && OWNER_ID.equals(oid))
                                    ? Optional.of(claim)
                                    : Optional.empty();
                        }
                        case "saveAndFlush" -> {
                            Claim saved = (Claim) args[0];
                            saved.setVersion(saved.getVersion() + 1L);
                            yield saved;
                        }
                        default -> throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                    }
            );
        }

        ClaimEventRepository claimEventRepository() {
            return new ClaimEventRepository() {
                @Override
                public ClaimEvent save(ClaimEvent event) {
                    ClaimEvent persisted = ClaimEvent.builder()
                            .id(UUID.randomUUID())
                            .claim(event.getClaim())
                            .fromStatus(event.getFromStatus())
                            .toStatus(event.getToStatus())
                            .actorUser(event.getActorUser())
                            .workflowRoleActed(event.getWorkflowRoleActed())
                            .action(event.getAction())
                            .comment(event.getComment())
                            .createdAt(Instant.now())
                            .build();
                    events.add(persisted);
                    return persisted;
                }

                @Override
                public Optional<ClaimEvent> findById(UUID id) {
                    return events.stream().filter(e -> e.getId().equals(id)).findFirst();
                }

                @Override
                public List<ClaimEvent> findByClaimIdOrderByCreatedAtAsc(UUID claimId) {
                    eventQueries.incrementAndGet();
                    return events.stream()
                            .filter(e -> e.getClaim().getId().equals(claimId))
                            .sorted(Comparator.comparing(ClaimEvent::getCreatedAt))
                            .toList();
                }

                @Override
                public List<ClaimEvent> findByClaimIdAndClaimOwnerUserIdOrderByCreatedAtAsc(
                        UUID claimId,
                        UUID ownerUserId
                ) {
                    eventQueries.incrementAndGet();
                    return events.stream()
                            .filter(e -> e.getClaim().getId().equals(claimId)
                                    && e.getClaim().getOwnerUser().getId().equals(ownerUserId))
                            .sorted(Comparator.comparing(ClaimEvent::getCreatedAt))
                            .toList();
                }
            };
        }

        UserAccountRepository userAccountRepository() {
            return proxy(UserAccountRepository.class, (proxy, method, args) -> {
                        if ("findById".equals(method.getName())) {
                            UUID uid = (UUID) args[0];
                            if (OWNER_ID.equals(uid)) return Optional.of(owner);
                            if (OTHER_ID.equals(uid)) return Optional.of(other);
                            return Optional.empty();
                        }
                        throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                    }
            );
        }
    }
}
