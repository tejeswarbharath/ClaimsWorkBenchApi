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
import com.ceci.claimsworkbenchapi.common.exception.ForbiddenOperationException;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import com.ceci.claimsworkbenchapi.documents.entity.ClaimDocument;
import com.ceci.claimsworkbenchapi.documents.repository.ClaimDocumentRepository;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationType;
import com.ceci.claimsworkbenchapi.notifications.service.ClaimNotificationPort;
import com.ceci.claimsworkbenchapi.workflow.dto.ClaimEventResponse;
import com.ceci.claimsworkbenchapi.workflow.dto.ClaimWorkflowActionRequest;
import com.ceci.claimsworkbenchapi.workflow.dto.ClaimWorkflowActionResponse;
import com.ceci.claimsworkbenchapi.workflow.dto.WorkflowActionType;
import com.ceci.claimsworkbenchapi.workflow.entity.ClaimEvent;
import com.ceci.claimsworkbenchapi.workflow.entity.WorkflowRole;
import com.ceci.claimsworkbenchapi.workflow.mapper.ClaimWorkflowMapper;
import com.ceci.claimsworkbenchapi.workflow.repository.ClaimEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClaimWorkflowServiceTest {

    private static final UUID OWNER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_USER_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID CLAIM_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");

    @Test
    void executesFullApprovalLifecycleAppendsAuditEventsAndPublishesNotifications() {
        TestHarness harness = new TestHarness(UserRole.CONTRIBUTOR, OWNER_ID);
        harness.seedClaim(CLAIM_ID, OWNER_ID, ClaimStatus.SUBMITTED, 0L);
        harness.seedDocument(CLAIM_ID, "police-report.pdf");

        // 1. Submitted -> Pending Director Approval
        ClaimWorkflowActionResponse step1 = harness.service.executeAction(
                CLAIM_ID,
                new ClaimWorkflowActionRequest(WorkflowActionType.SUBMIT_TO_DIRECTOR, "All docs verified", null),
                "\"0\""
        );
        assertThat(step1.claim().status()).isEqualTo(ClaimStatus.PENDING_DIRECTOR_APPROVAL);
        assertThat(step1.claim().editableByCurrentUser()).isFalse();
        assertThat(step1.claim().version()).isEqualTo(1L);
        assertThat(step1.event().fromStatus()).isEqualTo(ClaimStatus.SUBMITTED);
        assertThat(step1.event().toStatus()).isEqualTo(ClaimStatus.PENDING_DIRECTOR_APPROVAL);
        assertThat(step1.event().workflowRoleActed()).isEqualTo(WorkflowRole.ADJUSTER);
        assertThat(step1.availableActions()).containsExactlyInAnyOrder(
                WorkflowActionType.DIRECTOR_APPROVE,
                WorkflowActionType.DIRECTOR_REJECT
        );

        // 2. Pending Director Approval -> Pending Finance Approval
        ClaimWorkflowActionResponse step2 = harness.service.executeAction(
                CLAIM_ID,
                new ClaimWorkflowActionRequest(WorkflowActionType.DIRECTOR_APPROVE, "Director signed off", 1L),
                null
        );
        assertThat(step2.claim().status()).isEqualTo(ClaimStatus.PENDING_FINANCE_APPROVAL);
        assertThat(step2.event().workflowRoleActed()).isEqualTo(WorkflowRole.DIRECTOR);
        assertThat(step2.availableActions()).containsExactlyInAnyOrder(
                WorkflowActionType.FINANCE_APPROVE,
                WorkflowActionType.FINANCE_REJECT
        );

        // 3. Pending Finance Approval -> Customer Claim Pending (emits partner + customer CC adjuster)
        ClaimWorkflowActionResponse step3 = harness.service.executeAction(
                CLAIM_ID,
                new ClaimWorkflowActionRequest(WorkflowActionType.FINANCE_APPROVE, "Budget cleared", null),
                "\"2\""
        );
        assertThat(step3.claim().status()).isEqualTo(ClaimStatus.CUSTOMER_CLAIM_PENDING);
        assertThat(step3.event().workflowRoleActed()).isEqualTo(WorkflowRole.FINANCE);
        assertThat(step3.availableActions()).containsExactly(WorkflowActionType.MARK_COMPLETE);

        // 4. Customer Claim Pending -> Customer Claim Successful
        ClaimWorkflowActionResponse step4 = harness.service.executeAction(
                CLAIM_ID,
                new ClaimWorkflowActionRequest(WorkflowActionType.MARK_COMPLETE, "Repair delivered cleanly", null),
                "\"3\""
        );
        assertThat(step4.claim().status()).isEqualTo(ClaimStatus.CUSTOMER_CLAIM_SUCCESSFUL);
        assertThat(step4.event().workflowRoleActed()).isEqualTo(WorkflowRole.PARTNER_REPAIRER);
        assertThat(step4.availableActions()).isEmpty();

        // Audit timeline contains all 4 immutable transitions in chronological order
        List<ClaimEventResponse> events = harness.service.listClaimEvents(CLAIM_ID);
        assertThat(events).hasSize(4);
        assertThat(events).extracting(ClaimEventResponse::toStatus).containsExactly(
                ClaimStatus.PENDING_DIRECTOR_APPROVAL,
                ClaimStatus.PENDING_FINANCE_APPROVAL,
                ClaimStatus.CUSTOMER_CLAIM_PENDING,
                ClaimStatus.CUSTOMER_CLAIM_SUCCESSFUL
        );

        // Notification sequence matches all workflow stages
        assertThat(harness.publishedNotifications).extracting(ClaimNotificationEvent::type).containsExactly(
                ClaimNotificationType.DIRECTOR_REVIEW_REQUESTED,
                ClaimNotificationType.FINANCE_REVIEW_REQUESTED,
                ClaimNotificationType.PARTNER_REPAIR_DISPATCHED,
                ClaimNotificationType.CUSTOMER_REPAIR_IN_PROGRESS,
                ClaimNotificationType.CUSTOMER_CLAIM_COMPLETED
        );
        assertThat(harness.publishedNotifications.getFirst().documents())
                .extracting(ClaimNotificationEvent.DocumentReference::fileName)
                .containsExactly("police-report.pdf");
        assertThat(harness.publishedNotifications.get(3).claimAdjusterEmail())
                .isEqualTo("adjuster@protectyou.example");
    }

    @Test
    void handlesDirectorAndFinanceRejectionsWithFormattedReasonAndCap() {
        TestHarness harness = new TestHarness(UserRole.ADMIN, OWNER_ID);
        harness.seedClaim(CLAIM_ID, OWNER_ID, ClaimStatus.PENDING_DIRECTOR_APPROVAL, 1L);

        ClaimWorkflowActionResponse directorDenied = harness.service.executeAction(
                CLAIM_ID,
                new ClaimWorkflowActionRequest(WorkflowActionType.DIRECTOR_REJECT, "Missing police FIR", null),
                "\"1\""
        );
        assertThat(directorDenied.claim().status()).isEqualTo(ClaimStatus.DENIED);
        assertThat(directorDenied.claim().denialReason()).isEqualTo("Director rejected the claim: Missing police FIR");
        assertThat(directorDenied.claim().rejectionComment()).isEqualTo("Missing police FIR");
        assertThat(directorDenied.availableActions()).isEmpty();
        assertThat(harness.publishedNotifications).hasSize(1);
        assertThat(harness.publishedNotifications.getFirst().type()).isEqualTo(ClaimNotificationType.CUSTOMER_CLAIM_DENIED);
        assertThat(harness.publishedNotifications.getFirst().denialReason())
                .isEqualTo("Director rejected the claim: Missing police FIR");

        UUID secondClaimId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
        harness.seedClaim(secondClaimId, OWNER_ID, ClaimStatus.PENDING_FINANCE_APPROVAL, 2L);
        String longNote = "x".repeat(600);

        ClaimWorkflowActionResponse financeDenied = harness.service.executeAction(
                secondClaimId,
                new ClaimWorkflowActionRequest(WorkflowActionType.FINANCE_REJECT, longNote, null),
                null
        );
        assertThat(financeDenied.claim().status()).isEqualTo(ClaimStatus.DENIED);
        assertThat(financeDenied.claim().denialReason())
                .startsWith("Finance rejected the claim: ")
                .hasSize(500);
        assertThat(financeDenied.claim().rejectionComment()).isEqualTo(longNote);
    }

    @Test
    void enforcesCommentRequirementTransitionValidityOwnershipAndOptimisticLocking() {
        TestHarness harness = new TestHarness(UserRole.CONTRIBUTOR, OWNER_ID);
        harness.seedClaim(CLAIM_ID, OWNER_ID, ClaimStatus.PENDING_DIRECTOR_APPROVAL, 2L);

        // Missing rejection comment
        assertThatThrownBy(() -> harness.service.executeAction(
                CLAIM_ID,
                new ClaimWorkflowActionRequest(WorkflowActionType.DIRECTOR_REJECT, "   ", 2L),
                null
        )).isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("comment is required");

        // Invalid transition for current status
        assertThatThrownBy(() -> harness.service.executeAction(
                CLAIM_ID,
                new ClaimWorkflowActionRequest(WorkflowActionType.FINANCE_APPROVE, "Skip director", 2L),
                null
        )).isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("not allowed");

        // Stale ETag
        assertThatThrownBy(() -> harness.service.executeAction(
                CLAIM_ID,
                new ClaimWorkflowActionRequest(WorkflowActionType.DIRECTOR_APPROVE, "Ok", null),
                "\"1\""
        )).isInstanceOf(ConflictException.class);

        // Header/body mismatch
        assertThatThrownBy(() -> harness.service.executeAction(
                CLAIM_ID,
                new ClaimWorkflowActionRequest(WorkflowActionType.DIRECTOR_APPROVE, "Ok", 1L),
                "\"2\""
        )).isInstanceOf(BusinessValidationException.class);

        // Malformed header
        assertThatThrownBy(() -> harness.service.executeAction(
                CLAIM_ID,
                new ClaimWorkflowActionRequest(WorkflowActionType.DIRECTOR_APPROVE, "Ok", null),
                "\"abc\""
        )).isInstanceOf(BusinessValidationException.class);

        // Contributor cannot submit to Director without at least one uploaded supporting document
        UUID noDocClaimId = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
        harness.seedClaim(noDocClaimId, OWNER_ID, ClaimStatus.SUBMITTED, 0L);
        assertThatThrownBy(() -> harness.service.executeAction(
                noDocClaimId,
                new ClaimWorkflowActionRequest(WorkflowActionType.SUBMIT_TO_DIRECTOR, null, null),
                null
        )).isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("supporting document");

        // Shared read visibility allows Contributor to view Admin claim timeline, but blocks workflow mutations -> 403
        UUID otherClaimId = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
        harness.seedClaim(otherClaimId, OTHER_USER_ID, ClaimStatus.SUBMITTED, 0L);
        harness.seedDocument(otherClaimId, "admin-doc.pdf");

        assertThat(harness.service.listClaimEvents(otherClaimId)).isEmpty();
        assertThatThrownBy(() -> harness.service.executeAction(
                otherClaimId,
                new ClaimWorkflowActionRequest(WorkflowActionType.SUBMIT_TO_DIRECTOR, null, null),
                null
        )).isInstanceOf(ForbiddenOperationException.class);

        assertThatThrownBy(() -> harness.service.listClaimEvents(UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);

        // Admin CAN execute workflow actions on Contributor's claims
        TestHarness adminHarness = new TestHarness(UserRole.ADMIN, OWNER_ID);
        adminHarness.seedClaim(otherClaimId, OTHER_USER_ID, ClaimStatus.SUBMITTED, 0L);
        adminHarness.seedDocument(otherClaimId, "contributor-doc.pdf");
        ClaimWorkflowActionResponse adminTransition = adminHarness.service.executeAction(
                otherClaimId,
                new ClaimWorkflowActionRequest(WorkflowActionType.SUBMIT_TO_DIRECTOR, "Admin forwarding", null),
                null
        );
        assertThat(adminTransition.claim().status()).isEqualTo(ClaimStatus.PENDING_DIRECTOR_APPROVAL);
    }

    @Test
    void doesNotRollBackTransitionWhenNotificationPublishThrows() {
        TestHarness harness = new TestHarness(UserRole.ADMIN, OWNER_ID);
        harness.failOnPublish.set(true);
        harness.seedClaim(CLAIM_ID, OWNER_ID, ClaimStatus.SUBMITTED, 0L);
        harness.seedDocument(CLAIM_ID, "evidence.pdf");

        ClaimWorkflowActionResponse response = harness.service.executeAction(
                CLAIM_ID,
                new ClaimWorkflowActionRequest(WorkflowActionType.SUBMIT_TO_DIRECTOR, null, null),
                null
        );

        assertThat(response.claim().status()).isEqualTo(ClaimStatus.PENDING_DIRECTOR_APPROVAL);
        assertThat(harness.service.listClaimEvents(CLAIM_ID)).hasSize(1);
    }

    @Test
    void publishesNotificationsStrictlyAfterTransactionCommits() {
        List<String> steps = new ArrayList<>();
        AtomicBoolean inTx = new AtomicBoolean(false);

        TestHarness harness = new TestHarness(UserRole.ADMIN, OWNER_ID);
        harness.seedClaim(CLAIM_ID, OWNER_ID, ClaimStatus.SUBMITTED, 0L);
        harness.seedDocument(CLAIM_ID, "evidence.pdf");

        TransactionOperations txOps = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                steps.add("tx:start");
                inTx.set(true);
                try {
                    return action.doInTransaction(new SimpleTransactionStatus());
                } finally {
                    inTx.set(false);
                    steps.add("tx:commit");
                }
            }
        };

        ClaimNotificationPort spyPort = event -> {
            assertThat(inTx.get()).isFalse();
            steps.add("notify:" + event.type());
        };

        ClaimWorkflowService decoupled = harness.withTxAndPort(txOps, spyPort);
        decoupled.executeAction(
                CLAIM_ID,
                new ClaimWorkflowActionRequest(WorkflowActionType.SUBMIT_TO_DIRECTOR, "Check docs", null),
                "\"0\""
        );

        assertThat(steps).containsExactly("tx:start", "tx:commit", "notify:DIRECTOR_REVIEW_REQUESTED");
    }

    @Test
    void persistsOutboxEventsAtomicallyInsideSameWorkflowTransaction() {
        List<String> steps = new ArrayList<>();
        AtomicBoolean inTx = new AtomicBoolean(false);

        TestHarness harness = new TestHarness(UserRole.ADMIN, OWNER_ID);
        harness.seedClaim(CLAIM_ID, OWNER_ID, ClaimStatus.PENDING_FINANCE_APPROVAL, 2L);

        TransactionOperations txOps = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                steps.add("tx:start");
                inTx.set(true);
                try {
                    return action.doInTransaction(new SimpleTransactionStatus());
                } finally {
                    inTx.set(false);
                    steps.add("tx:commit");
                }
            }
        };

        ClaimNotificationPort transactionalOutboxPort = new ClaimNotificationPort() {
            @Override
            public boolean persistsInCurrentTransaction() {
                return true;
            }

            @Override
            public void publish(ClaimNotificationEvent event) {
                assertThat(inTx.get()).isTrue();
                steps.add("outbox:" + event.type());
            }
        };

        ClaimWorkflowService atomicOutboxService = harness.withTxAndPort(txOps, transactionalOutboxPort);
        atomicOutboxService.executeAction(
                CLAIM_ID,
                new ClaimWorkflowActionRequest(WorkflowActionType.FINANCE_APPROVE, "Approved", 2L),
                null
        );

        assertThat(steps).containsExactly(
                "tx:start",
                "outbox:PARTNER_REPAIR_DISPATCHED",
                "outbox:CUSTOMER_REPAIR_IN_PROGRESS",
                "tx:commit"
        );
    }

    private static final class TestHarness {
        private final Map<UUID, UserAccount> users = new ConcurrentHashMap<>();
        private final Map<UUID, Claim> claims = new ConcurrentHashMap<>();
        private final List<ClaimEvent> storedEvents = new ArrayList<>();
        private final Map<UUID, List<ClaimDocument>> documentsByClaim = new ConcurrentHashMap<>();
        private final List<ClaimNotificationEvent> publishedNotifications = new ArrayList<>();
        private final AtomicBoolean failOnPublish = new AtomicBoolean(false);
        private final ClaimRepository claimRepository;
        private final ClaimEventRepository claimEventRepository;
        private final ClaimDocumentRepository claimDocumentRepository;
        private final UserAccountRepository userAccountRepository;
        private final CurrentUserProvider currentUserProvider;
        private final ClaimWorkflowService service;

        private TestHarness(UserRole currentRole, UUID currentUserId) {
            UserAccount currentUser = UserAccount.builder()
                    .id(currentUserId)
                    .name(currentRole == UserRole.ADMIN ? "Aarav Mehta" : "Maya Lin")
                    .email(currentRole.name().toLowerCase() + "@protectyou.insure")
                    .passwordHash("hash")
                    .role(currentRole)
                    .build();
            users.put(currentUserId, currentUser);

            UserAccount otherUser = UserAccount.builder()
                    .id(OTHER_USER_ID)
                    .name("Other Owner")
                    .email("other@protectyou.insure")
                    .passwordHash("hash")
                    .role(UserRole.CONTRIBUTOR)
                    .build();
            users.put(OTHER_USER_ID, otherUser);

            ClaimRepository claimRepository = proxy(ClaimRepository.class, (method, args) -> {
                switch (method.getName()) {
                    case "findWithDetailsById" -> {
                        return Optional.ofNullable(claims.get((UUID) args[0]));
                    }
                    case "findWithDetailsByIdAndOwnerUserId" -> {
                        UUID claimId = (UUID) args[0];
                        UUID ownerId = (UUID) args[1];
                        Claim found = claims.get(claimId);
                        if (found != null && found.getOwnerUser().getId().equals(ownerId)) {
                            return Optional.of(found);
                        }
                        return Optional.empty();
                    }
                    case "saveAndFlush" -> {
                        Claim claim = (Claim) args[0];
                        claim.setVersion(claim.getVersion() == null ? 0L : claim.getVersion() + 1L);
                        claims.put(claim.getId(), claim);
                        return claim;
                    }
                    default -> throw new UnsupportedOperationException("Unexpected ClaimRepository call: " + method.getName());
                }
            });

            ClaimEventRepository claimEventRepository = new ClaimEventRepository() {
                @Override
                public ClaimEvent save(ClaimEvent event) {
                    ClaimEvent persisted = ClaimEvent.builder()
                            .id(event.getId() != null ? event.getId() : UUID.randomUUID())
                            .claim(event.getClaim())
                            .fromStatus(event.getFromStatus())
                            .toStatus(event.getToStatus())
                            .actorUser(event.getActorUser())
                            .workflowRoleActed(event.getWorkflowRoleActed())
                            .action(event.getAction())
                            .comment(event.getComment())
                            .createdAt(event.getCreatedAt() != null ? event.getCreatedAt() : Instant.now())
                            .build();
                    storedEvents.add(persisted);
                    return persisted;
                }

                @Override
                public Optional<ClaimEvent> findById(UUID id) {
                    return storedEvents.stream().filter(e -> e.getId().equals(id)).findFirst();
                }

                @Override
                public List<ClaimEvent> findByClaimIdOrderByCreatedAtAsc(UUID claimId) {
                    return storedEvents.stream()
                            .filter(e -> e.getClaim().getId().equals(claimId))
                            .sorted(Comparator.comparing(ClaimEvent::getCreatedAt))
                            .toList();
                }

                @Override
                public List<ClaimEvent> findByClaimIdAndClaimOwnerUserIdOrderByCreatedAtAsc(UUID claimId, UUID ownerUserId) {
                    return storedEvents.stream()
                            .filter(e -> e.getClaim().getId().equals(claimId)
                                    && e.getClaim().getOwnerUser().getId().equals(ownerUserId))
                            .sorted(Comparator.comparing(ClaimEvent::getCreatedAt))
                            .toList();
                }
            };

            ClaimDocumentRepository claimDocumentRepository = proxy(ClaimDocumentRepository.class, (method, args) -> {
                if ("findByClaimIdOrderByUploadedAtDesc".equals(method.getName())
                        || "findByClaimIdAndClaimOwnerUserIdOrderByUploadedAtDesc".equals(method.getName())) {
                    UUID claimId = (UUID) args[0];
                    return documentsByClaim.getOrDefault(claimId, List.of());
                }
                throw new UnsupportedOperationException("Unexpected ClaimDocumentRepository call: " + method.getName());
            });

            UserAccountRepository userAccountRepository = proxy(UserAccountRepository.class, (method, args) -> {
                if ("findById".equals(method.getName())) {
                    return Optional.ofNullable(users.get((UUID) args[0]));
                }
                throw new UnsupportedOperationException("Unexpected UserAccountRepository call: " + method.getName());
            });

            CurrentUserProvider currentUserProvider = new CurrentUserProvider() {
                @Override
                public AuthenticatedUser getCurrentUser() {
                    return new AuthenticatedUser(
                            currentUser.getId(),
                            currentUser.getName(),
                            currentUser.getEmail(),
                            currentUser.getRole(),
                            null
                    );
                }
            };

            ClaimNotificationPort notificationPort = event -> {
                if (failOnPublish.get()) {
                    throw new IllegalStateException("Simulated broker outage");
                }
                publishedNotifications.add(event);
            };

            this.claimRepository = claimRepository;
            this.claimEventRepository = claimEventRepository;
            this.claimDocumentRepository = claimDocumentRepository;
            this.userAccountRepository = userAccountRepository;
            this.currentUserProvider = currentUserProvider;
            this.service = new ClaimWorkflowService(
                    claimRepository,
                    claimEventRepository,
                    claimDocumentRepository,
                    userAccountRepository,
                    currentUserProvider,
                    new ClaimMapper(),
                    new ClaimWorkflowMapper(),
                    notificationPort
            );
        }

        private ClaimWorkflowService withTxAndPort(
                TransactionOperations txOps,
                ClaimNotificationPort notificationPort
        ) {
            return new ClaimWorkflowService(
                    claimRepository,
                    claimEventRepository,
                    claimDocumentRepository,
                    userAccountRepository,
                    currentUserProvider,
                    new ClaimMapper(),
                    new ClaimWorkflowMapper(),
                    notificationPort,
                    txOps
            );
        }

        private void seedClaim(UUID claimId, UUID ownerId, ClaimStatus status, long version) {
            UserAccount owner = users.get(ownerId);
            Claimant claimant = Claimant.builder()
                    .id(UUID.randomUUID())
                    .name("Alex Claimant")
                    .email("customer@example.com")
                    .contactNumber("+1-555-0101")
                    .addressLine1("100 Main St")
                    .city("Austin")
                    .pinCode("78701")
                    .build();
            Policy policy = Policy.builder()
                    .id(UUID.randomUUID())
                    .insuranceName("ProtectYou Auto Premier")
                    .insuranceType(InsuranceTier.PLATINUM_TIER)
                    .market(Market.US)
                    .currency("USD")
                    .totalInsuredSum(new BigDecimal("50000.00"))
                    .build();
            Claim claim = Claim.builder()
                    .id(claimId)
                    .ownerUser(owner)
                    .claimant(claimant)
                    .policy(policy)
                    .claimingAsset(ClaimingAsset.CARS)
                    .incidentType(IncidentType.ROAD_ACCIDENT)
                    .incidentInspectionAuthority(InspectionAuthority.POLICE)
                    .incidentLocation("Austin, TX")
                    .settlementType(SettlementType.CASHLESS_GARAGE_REPAIR)
                    .directorName("Elena Director")
                    .directorEmail("director@protectyou.example")
                    .claimAdjusterName("Jordan Adjuster")
                    .claimAdjusterEmail("adjuster@protectyou.example")
                    .estimatedTotalRepairCosts(new BigDecimal("12500.00"))
                    .totalInsuredSum(new BigDecimal("50000.00"))
                    .partnerRepairCompany("Apex Auto Body")
                    .repairContactName("Sam Mechanic")
                    .repairContactNumber("+1-555-0199")
                    .repairContactEmail("dispatch@apexauto.example")
                    .repairCompanyFullAddress("742 Garage Way, Austin, TX")
                    .status(status)
                    .version(version)
                    .createdAt(Instant.now())
                    .updatedAt(Instant.now())
                    .build();
            claims.put(claimId, claim);
        }

        private void seedDocument(UUID claimId, String fileName) {
            Claim claim = claims.get(claimId);
            ClaimDocument doc = ClaimDocument.builder()
                    .id(UUID.randomUUID())
                    .claim(claim)
                    .fileName(fileName)
                    .contentType("application/pdf")
                    .sizeBytes(1024L)
                    .storageUri("gs://protectyou-claims-documents/claims/" + claimId + "/" + fileName)
                    .consoleUrl("https://console.cloud.google.com/storage/browser/protectyou-claims-documents")
                    .uploadedByUser(claim.getOwnerUser())
                    .uploadedAt(Instant.now())
                    .build();
            documentsByClaim.computeIfAbsent(claimId, ignored -> new ArrayList<>()).add(doc);
        }
    }

    @FunctionalInterface
    private interface MethodHandler {
        Object handle(java.lang.reflect.Method method, Object[] args);
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> iface, MethodHandler handler) {
        return (T) Proxy.newProxyInstance(
                iface.getClassLoader(),
                new Class<?>[]{iface},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            case "toString" -> iface.getSimpleName() + "Proxy";
                            default -> null;
                        };
                    }
                    return handler.handle(method, args);
                }
        );
    }
}
