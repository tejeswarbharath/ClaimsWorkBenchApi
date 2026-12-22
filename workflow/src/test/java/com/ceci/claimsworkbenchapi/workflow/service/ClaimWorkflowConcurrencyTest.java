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
import com.ceci.claimsworkbenchapi.common.exception.BusinessValidationException;
import com.ceci.claimsworkbenchapi.common.exception.ConflictException;
import com.ceci.claimsworkbenchapi.documents.entity.ClaimDocument;
import com.ceci.claimsworkbenchapi.documents.repository.ClaimDocumentRepository;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationType;
import com.ceci.claimsworkbenchapi.workflow.dto.ClaimWorkflowActionRequest;
import com.ceci.claimsworkbenchapi.workflow.dto.ClaimWorkflowActionResponse;
import com.ceci.claimsworkbenchapi.workflow.dto.WorkflowActionType;
import com.ceci.claimsworkbenchapi.workflow.entity.ClaimEvent;
import com.ceci.claimsworkbenchapi.workflow.mapper.ClaimWorkflowMapper;
import com.ceci.claimsworkbenchapi.workflow.repository.ClaimEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class ClaimWorkflowConcurrencyTest {

    @Test
    void concurrentWorkflowTransitionsAllowOnlyOneWinnerWithoutDuplicateAuditOrNotification() throws Exception {
        UUID ownerId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID claimId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        UserAccount owner = UserAccount.builder()
                .id(ownerId)
                .name("Maya Lin")
                .email("contributor@protectyou.insure")
                .passwordHash("hash")
                .role(UserRole.CONTRIBUTOR)
                .build();

        Map<UUID, Claim> store = new ConcurrentHashMap<>();
        store.put(claimId, buildClaim(claimId, owner));
        List<ClaimEvent> events = new CopyOnWriteArrayList<>();
        List<ClaimNotificationEvent> notifications = new CopyOnWriteArrayList<>();
        Object lock = new Object();

        ClaimRepository claimRepo = (ClaimRepository) Proxy.newProxyInstance(
                ClaimRepository.class.getClassLoader(),
                new Class<?>[]{ClaimRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findWithDetailsById" -> {
                        synchronized (lock) {
                            Claim found = store.get((UUID) args[0]);
                            yield found != null ? Optional.of(copyClaim(found)) : Optional.empty();
                        }
                    }
                    case "findWithDetailsByIdAndOwnerUserId" -> {
                        synchronized (lock) {
                            Claim found = store.get((UUID) args[0]);
                            if (found != null && Objects.equals(found.getOwnerUser().getId(), args[1])) {
                                yield Optional.of(copyClaim(found));
                            }
                            yield Optional.empty();
                        }
                    }
                    case "saveAndFlush" -> {
                        synchronized (lock) {
                            Claim incoming = (Claim) args[0];
                            Claim current = store.get(incoming.getId());
                            if (!Objects.equals(current.getVersion(), incoming.getVersion())) {
                                throw new ObjectOptimisticLockingFailureException(Claim.class, incoming.getId());
                            }
                            Claim updated = copyClaim(incoming);
                            updated.setVersion(current.getVersion() + 1L);
                            store.put(updated.getId(), updated);
                            yield copyClaim(updated);
                        }
                    }
                    default -> throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                }
        );

        ClaimEventRepository eventRepo = new ClaimEventRepository() {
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
            public List<ClaimEvent> findByClaimIdOrderByCreatedAtAsc(UUID cid) {
                return events.stream()
                        .filter(e -> e.getClaim().getId().equals(cid))
                        .sorted(Comparator.comparing(ClaimEvent::getCreatedAt))
                        .toList();
            }

            @Override
            public List<ClaimEvent> findByClaimIdAndClaimOwnerUserIdOrderByCreatedAtAsc(UUID cid, UUID oid) {
                return events.stream()
                        .filter(e -> e.getClaim().getId().equals(cid))
                        .sorted(Comparator.comparing(ClaimEvent::getCreatedAt))
                        .toList();
            }
        };

        ClaimDocument seedDoc = ClaimDocument.builder()
                .id(UUID.randomUUID())
                .claim(store.get(claimId))
                .fileName("evidence.pdf")
                .contentType("application/pdf")
                .sizeBytes(256L)
                .storageUri("gs://protectyou-claims-documents/claims/" + claimId + "/evidence.pdf")
                .consoleUrl("https://console.cloud.google.com/storage/browser/_details/protectyou-claims-documents")
                .uploadedByUser(owner)
                .uploadedAt(Instant.now())
                .build();
        ClaimDocumentRepository docRepo = (ClaimDocumentRepository) Proxy.newProxyInstance(
                ClaimDocumentRepository.class.getClassLoader(),
                new Class<?>[]{ClaimDocumentRepository.class},
                (proxy, method, args) -> List.of(seedDoc)
        );

        UserAccountRepository userRepo = (UserAccountRepository) Proxy.newProxyInstance(
                UserAccountRepository.class.getClassLoader(),
                new Class<?>[]{UserAccountRepository.class},
                (proxy, method, args) -> Optional.of(owner)
        );

        CurrentUserProvider currentUserProvider = new CurrentUserProvider() {
            @Override
            public AuthenticatedUser getCurrentUser() {
                return new AuthenticatedUser(ownerId, owner.getName(), owner.getEmail(), owner.getRole(), null);
            }
        };

        ClaimWorkflowService service = new ClaimWorkflowService(
                claimRepo,
                eventRepo,
                docRepo,
                userRepo,
                currentUserProvider,
                new ClaimMapper(),
                new ClaimWorkflowMapper(),
                notifications::add
        );

        int threads = 6;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger winners = new AtomicInteger(0);
        AtomicInteger rejected = new AtomicInteger(0);
        List<Throwable> unexpectedErrors = new ArrayList<>();

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    try {
                        ClaimWorkflowActionResponse response = service.executeAction(
                                claimId,
                                new ClaimWorkflowActionRequest(WorkflowActionType.SUBMIT_TO_DIRECTOR, "Go", null),
                                "\"0\""
                        );
                        assertThat(response.claim().version()).isEqualTo(1L);
                        assertThat(response.claim().status()).isEqualTo(ClaimStatus.PENDING_DIRECTOR_APPROVAL);
                        winners.incrementAndGet();
                    } catch (ConflictException | BusinessValidationException expectedRace) {
                        rejected.incrementAndGet();
                    } catch (Throwable t) {
                        synchronized (unexpectedErrors) {
                            unexpectedErrors.add(t);
                        }
                    }
                    return null;
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> f : futures) {
                f.get(10, TimeUnit.SECONDS);
            }

            assertThat(unexpectedErrors).isEmpty();
            assertThat(winners.get()).isEqualTo(1);
            assertThat(rejected.get()).isEqualTo(threads - 1);
            assertThat(events).hasSize(1);
            assertThat(notifications).hasSize(1);
            assertThat(notifications.getFirst().type()).isEqualTo(ClaimNotificationType.DIRECTOR_REVIEW_REQUESTED);
            assertThat(store.get(claimId).getStatus()).isEqualTo(ClaimStatus.PENDING_DIRECTOR_APPROVAL);
            assertThat(store.get(claimId).getVersion()).isEqualTo(1L);
        } finally {
            pool.shutdownNow();
        }
    }

    private static Claim buildClaim(UUID claimId, UserAccount owner) {
        Instant now = Instant.now();
        return Claim.builder()
                .id(claimId)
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

    private static Claim copyClaim(Claim source) {
        return Claim.builder()
                .id(source.getId())
                .ownerUser(source.getOwnerUser())
                .claimant(source.getClaimant())
                .policy(source.getPolicy())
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
