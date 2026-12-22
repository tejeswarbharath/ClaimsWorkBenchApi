package com.ceci.claimsworkbenchapi;

import com.ceci.claimsworkbenchapi.auth.config.SecurityConfig;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import com.ceci.claimsworkbenchapi.auth.service.CurrentUserProvider;
import com.ceci.claimsworkbenchapi.auth.service.JwtService;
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
import com.ceci.claimsworkbenchapi.common.exception.GlobalExceptionHandler;
import com.ceci.claimsworkbenchapi.documents.entity.ClaimDocument;
import com.ceci.claimsworkbenchapi.documents.repository.ClaimDocumentRepository;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationType;
import com.ceci.claimsworkbenchapi.notifications.service.ClaimNotificationPort;
import com.ceci.claimsworkbenchapi.workflow.controller.ClaimWorkflowController;
import com.ceci.claimsworkbenchapi.workflow.entity.ClaimEvent;
import com.ceci.claimsworkbenchapi.workflow.mapper.ClaimWorkflowMapper;
import com.ceci.claimsworkbenchapi.workflow.repository.ClaimEventRepository;
import com.ceci.claimsworkbenchapi.workflow.service.ClaimWorkflowService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.support.DependencyInjectionTestExecutionListener;
import org.springframework.test.context.support.DirtiesContextTestExecutionListener;
import org.springframework.test.context.web.ServletTestExecutionListener;
import org.springframework.test.web.servlet.MockMvc;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ClaimWorkflowController.class)
@ActiveProfiles("test")
@Import({
        SecurityConfig.class,
        GlobalExceptionHandler.class,
        JwtService.class,
        CurrentUserProvider.class,
        ClaimMapper.class,
        ClaimWorkflowMapper.class,
        ClaimWorkflowService.class,
        ClaimWorkflowControllerWebMvcTest.StubConfig.class
})
@TestExecutionListeners(
        listeners = {
                ServletTestExecutionListener.class,
                DependencyInjectionTestExecutionListener.class,
                DirtiesContextTestExecutionListener.class
        },
        mergeMode = TestExecutionListeners.MergeMode.REPLACE_DEFAULTS
)
class ClaimWorkflowControllerWebMvcTest {

    private static final UUID ADMIN_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID CONTRIBUTOR_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private InMemoryStore store;

    private String adminToken;
    private String contributorToken;
    private UUID contributorClaimId;
    private UUID adminClaimId;

    @BeforeEach
    void setUp() {
        store.reset();
        adminToken = jwtService.generateToken(store.users.get(ADMIN_ID));
        contributorToken = jwtService.generateToken(store.users.get(CONTRIBUTOR_ID));
        contributorClaimId = store.seedClaim(CONTRIBUTOR_ID, ClaimStatus.SUBMITTED, 0L);
        adminClaimId = store.seedClaim(ADMIN_ID, ClaimStatus.PENDING_DIRECTOR_APPROVAL, 1L);
    }

    @Test
    void unauthenticatedRequestsReturnConsistent401ApiError() throws Exception {
        mockMvc.perform(post("/api/claims/{id}/workflow/actions", contributorClaimId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"SUBMIT_TO_DIRECTOR\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")));

        mockMvc.perform(get("/api/claims/{id}/events", contributorClaimId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")));
    }

    @Test
    void executesWorkflowActionAndListsImmutableEventsWithOwnerScoping() throws Exception {
        // Submitting to Director without a supporting document returns 400 validation error
        UUID noDocClaimId = store.seedClaim(CONTRIBUTOR_ID, ClaimStatus.SUBMITTED, 0L);
        mockMvc.perform(post("/api/claims/{id}/workflow/actions", noDocClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken)
                        .header(HttpHeaders.IF_MATCH, "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"SUBMIT_TO_DIRECTOR\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("BUSINESS_VALIDATION_ERROR")));

        store.seedDocument(contributorClaimId, "evidence.pdf");
        mockMvc.perform(post("/api/claims/{id}/workflow/actions", contributorClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken)
                        .header(HttpHeaders.IF_MATCH, "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"SUBMIT_TO_DIRECTOR\",\"comment\":\"Verified estimates\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""))
                .andExpect(jsonPath("$.claim.status", is("PENDING_DIRECTOR_APPROVAL")))
                .andExpect(jsonPath("$.claim.editableByCurrentUser", is(false)))
                .andExpect(jsonPath("$.event.action", is("SUBMIT_TO_DIRECTOR")))
                .andExpect(jsonPath("$.event.workflowRoleActed", is("ADJUSTER")))
                .andExpect(jsonPath("$.availableActions", hasSize(2)));

        mockMvc.perform(get("/api/claims/{id}/events", contributorClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].toStatus", is("PENDING_DIRECTOR_APPROVAL")))
                .andExpect(jsonPath("$[0].comment", is("Verified estimates")));

        // Admin CAN view Contributor claim timeline and approve Contributor's claim cleanly
        mockMvc.perform(get("/api/claims/{id}/events", contributorClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)));

        mockMvc.perform(post("/api/claims/{id}/workflow/actions", contributorClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(HttpHeaders.IF_MATCH, "\"1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"DIRECTOR_APPROVE\",\"comment\":\"Admin reviewed Contributor claim\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.claim.status", is("PENDING_FINANCE_APPROVAL")));

        // Unknown claim returns 404
        mockMvc.perform(get("/api/claims/{id}/events", UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is("RESOURCE_NOT_FOUND")));
    }

    @Test
    void returns400OnMissingRejectionCommentAnd409OnStaleIfMatch() throws Exception {
        mockMvc.perform(post("/api/claims/{id}/workflow/actions", adminClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(HttpHeaders.IF_MATCH, "\"1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"DIRECTOR_REJECT\",\"comment\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("BUSINESS_VALIDATION_ERROR")));

        mockMvc.perform(post("/api/claims/{id}/workflow/actions", adminClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(HttpHeaders.IF_MATCH, "\"99\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"DIRECTOR_APPROVE\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("CONFLICT")));
    }

    @Test
    void drivesFullDirectorFinanceCompletionRejectAndCrossUser404Isolation() throws Exception {
        // Invalid transition for current status -> 400
        mockMvc.perform(post("/api/claims/{id}/workflow/actions", adminClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(HttpHeaders.IF_MATCH, "\"1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"SUBMIT_TO_DIRECTOR\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("BUSINESS_VALIDATION_ERROR")));

        // Contributor can view Admin claim timeline, but workflow transition on Admin claim is forbidden -> 403
        mockMvc.perform(get("/api/claims/{id}/events", adminClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/claims/{id}/workflow/actions", adminClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken)
                        .header(HttpHeaders.IF_MATCH, "\"1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"DIRECTOR_APPROVE\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("FORBIDDEN")));

        // 1. Director Approve -> PENDING_FINANCE_APPROVAL (v2)
        mockMvc.perform(post("/api/claims/{id}/workflow/actions", adminClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(HttpHeaders.IF_MATCH, "\"1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"DIRECTOR_APPROVE\",\"comment\":\"Approved for finance\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"2\""))
                .andExpect(jsonPath("$.claim.status", is("PENDING_FINANCE_APPROVAL")))
                .andExpect(jsonPath("$.event.workflowRoleActed", is("DIRECTOR")));

        // Finance reject with missing comment -> 400
        mockMvc.perform(post("/api/claims/{id}/workflow/actions", adminClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(HttpHeaders.IF_MATCH, "\"2\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"FINANCE_REJECT\",\"comment\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("BUSINESS_VALIDATION_ERROR")));

        // 2. Finance Approve -> CUSTOMER_CLAIM_PENDING (v3)
        mockMvc.perform(post("/api/claims/{id}/workflow/actions", adminClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(HttpHeaders.IF_MATCH, "\"2\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"FINANCE_APPROVE\",\"comment\":\"Settlement approved\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"3\""))
                .andExpect(jsonPath("$.claim.status", is("CUSTOMER_CLAIM_PENDING")))
                .andExpect(jsonPath("$.event.workflowRoleActed", is("FINANCE")))
                .andExpect(jsonPath("$.availableActions", hasSize(1)));

        // 3. Mark Complete -> CUSTOMER_CLAIM_SUCCESSFUL (v4)
        mockMvc.perform(post("/api/claims/{id}/workflow/actions", adminClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(HttpHeaders.IF_MATCH, "\"3\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"MARK_COMPLETE\",\"comment\":\"Repaired and handed over\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"4\""))
                .andExpect(jsonPath("$.claim.status", is("CUSTOMER_CLAIM_SUCCESSFUL")))
                .andExpect(jsonPath("$.event.workflowRoleActed", is("PARTNER_REPAIRER")))
                .andExpect(jsonPath("$.availableActions", hasSize(0)));

        mockMvc.perform(get("/api/claims/{id}/events", adminClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].action", is("DIRECTOR_APPROVED")))
                .andExpect(jsonPath("$[1].action", is("FINANCE_APPROVED")))
                .andExpect(jsonPath("$[2].action", is("CLAIM_MARKED_COMPLETE")));

        assertThat(store.notifications).extracting(ClaimNotificationEvent::type).containsExactly(
                ClaimNotificationType.FINANCE_REVIEW_REQUESTED,
                ClaimNotificationType.PARTNER_REPAIR_DISPATCHED,
                ClaimNotificationType.CUSTOMER_REPAIR_IN_PROGRESS,
                ClaimNotificationType.CUSTOMER_CLAIM_COMPLETED
        );

        // Separate claim: Finance Reject -> DENIED
        UUID financeClaimId = store.seedClaim(CONTRIBUTOR_ID, ClaimStatus.PENDING_FINANCE_APPROVAL, 0L);
        mockMvc.perform(post("/api/claims/{id}/workflow/actions", financeClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken)
                        .header(HttpHeaders.IF_MATCH, "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"FINANCE_REJECT\",\"comment\":\"Exceeds policy ceiling\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""))
                .andExpect(jsonPath("$.claim.status", is("DENIED")))
                .andExpect(jsonPath("$.claim.denialReason", is("Finance rejected the claim: Exceeds policy ceiling")))
                .andExpect(jsonPath("$.availableActions", hasSize(0)));
    }

    @TestConfiguration
    static class StubConfig {

        @Bean
        InMemoryStore inMemoryStore() {
            return new InMemoryStore();
        }

        @Bean
        UserAccountRepository userAccountRepository(InMemoryStore store) {
            return proxy(UserAccountRepository.class, (method, args) -> {
                if ("findById".equals(method.getName())) {
                    return Optional.ofNullable(store.users.get((UUID) args[0]));
                }
                if ("findByEmailIgnoreCase".equals(method.getName())) {
                    String email = (String) args[0];
                    return store.users.values().stream()
                            .filter(u -> u.getEmail().equalsIgnoreCase(email))
                            .findFirst();
                }
                return null;
            });
        }

        @Bean
        ClaimRepository claimRepository(InMemoryStore store) {
            return proxy(ClaimRepository.class, (method, args) -> {
                if ("findWithDetailsById".equals(method.getName())) {
                    return Optional.ofNullable(store.claims.get((UUID) args[0]));
                }
                if ("findWithDetailsByIdAndOwnerUserId".equals(method.getName())) {
                    UUID claimId = (UUID) args[0];
                    UUID ownerId = (UUID) args[1];
                    Claim claim = store.claims.get(claimId);
                    if (claim != null && claim.getOwnerUser().getId().equals(ownerId)) {
                        return Optional.of(claim);
                    }
                    return Optional.empty();
                }
                if ("saveAndFlush".equals(method.getName())) {
                    Claim claim = (Claim) args[0];
                    claim.setVersion(claim.getVersion() == null ? 0L : claim.getVersion() + 1L);
                    store.claims.put(claim.getId(), claim);
                    return claim;
                }
                return null;
            });
        }

        @Bean
        ClaimEventRepository claimEventRepository(InMemoryStore store) {
            return new ClaimEventRepository() {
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
                            .createdAt(Instant.now())
                            .build();
                    store.events.add(persisted);
                    return persisted;
                }

                @Override
                public Optional<ClaimEvent> findById(UUID id) {
                    return store.events.stream().filter(e -> e.getId().equals(id)).findFirst();
                }

                @Override
                public List<ClaimEvent> findByClaimIdOrderByCreatedAtAsc(UUID claimId) {
                    return store.events.stream()
                            .filter(e -> e.getClaim().getId().equals(claimId))
                            .sorted(Comparator.comparing(ClaimEvent::getCreatedAt))
                            .toList();
                }

                @Override
                public List<ClaimEvent> findByClaimIdAndClaimOwnerUserIdOrderByCreatedAtAsc(UUID claimId, UUID ownerUserId) {
                    return store.events.stream()
                            .filter(e -> e.getClaim().getId().equals(claimId)
                                    && e.getClaim().getOwnerUser().getId().equals(ownerUserId))
                            .sorted(Comparator.comparing(ClaimEvent::getCreatedAt))
                            .toList();
                }
            };
        }

        @Bean
        ClaimDocumentRepository claimDocumentRepository(InMemoryStore store) {
            return proxy(ClaimDocumentRepository.class, (method, args) -> {
                if ("findByClaimIdOrderByUploadedAtDesc".equals(method.getName())
                        || "findByClaimIdAndClaimOwnerUserIdOrderByUploadedAtDesc".equals(method.getName())) {
                    UUID claimId = (UUID) args[0];
                    return store.documentsByClaim.getOrDefault(claimId, List.of());
                }
                return null;
            });
        }

        @Bean
        ClaimNotificationPort claimNotificationPort(InMemoryStore store) {
            return store.notifications::add;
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

    static final class InMemoryStore {
        final Map<UUID, UserAccount> users = new ConcurrentHashMap<>();
        final Map<UUID, Claim> claims = new ConcurrentHashMap<>();
        final List<ClaimEvent> events = new ArrayList<>();
        final Map<UUID, List<ClaimDocument>> documentsByClaim = new ConcurrentHashMap<>();
        final List<ClaimNotificationEvent> notifications = new ArrayList<>();

        void reset() {
            users.clear();
            claims.clear();
            events.clear();
            documentsByClaim.clear();
            notifications.clear();
            users.put(ADMIN_ID, UserAccount.builder()
                    .id(ADMIN_ID)
                    .name("Aarav Mehta")
                    .email("admin@protectyou.insure")
                    .passwordHash("$2a$10$dummy")
                    .role(UserRole.ADMIN)
                    .build());
            users.put(CONTRIBUTOR_ID, UserAccount.builder()
                    .id(CONTRIBUTOR_ID)
                    .name("Maya Lin")
                    .email("contributor@protectyou.insure")
                    .passwordHash("$2a$10$dummy")
                    .role(UserRole.CONTRIBUTOR)
                    .build());
        }

        UUID seedClaim(UUID ownerId, ClaimStatus status, long version) {
            UUID claimId = UUID.randomUUID();
            Claim claim = Claim.builder()
                    .id(claimId)
                    .ownerUser(users.get(ownerId))
                    .claimant(Claimant.builder()
                            .id(UUID.randomUUID())
                            .name("Jordan Miles")
                            .email("jordan@example.com")
                            .contactNumber("+1-555-0100")
                            .addressLine1("100 Market St")
                            .city("Seattle")
                            .pinCode("98101")
                            .build())
                    .policy(Policy.builder()
                            .id(UUID.randomUUID())
                            .insuranceName("ProtectYou Auto Premier")
                            .insuranceType(InsuranceTier.PLATINUM_TIER)
                            .market(Market.US)
                            .currency("USD")
                            .totalInsuredSum(new BigDecimal("60000.00"))
                            .build())
                    .claimingAsset(ClaimingAsset.CARS)
                    .incidentType(IncidentType.ROAD_ACCIDENT)
                    .incidentInspectionAuthority(InspectionAuthority.POLICE)
                    .incidentLocation("I-5, Seattle WA")
                    .settlementType(SettlementType.CASHLESS_GARAGE_REPAIR)
                    .directorName("Elena Director")
                    .directorEmail("director@protectyou.example")
                    .claimAdjusterName("Sam Adjuster")
                    .claimAdjusterEmail("adjuster@protectyou.example")
                    .estimatedTotalRepairCosts(new BigDecimal("8500.00"))
                    .totalInsuredSum(new BigDecimal("60000.00"))
                    .partnerRepairCompany("Apex Auto Body")
                    .repairContactName("Lee Repair")
                    .repairContactNumber("+1-555-0144")
                    .repairContactEmail("repair@apexauto.example")
                    .repairCompanyFullAddress("200 Shop Ave, Seattle WA")
                    .status(status)
                    .version(version)
                    .createdAt(Instant.now())
                    .updatedAt(Instant.now())
                    .build();
            claims.put(claimId, claim);
            return claimId;
        }

        void seedDocument(UUID claimId, String fileName) {
            Claim claim = claims.get(claimId);
            ClaimDocument doc = ClaimDocument.builder()
                    .id(UUID.randomUUID())
                    .claim(claim)
                    .fileName(fileName)
                    .contentType("application/pdf")
                    .sizeBytes(512L)
                    .storageUri("gs://protectyou-claims-documents-test/claims/" + claimId + "/" + fileName)
                    .consoleUrl("https://console.cloud.google.com/storage/browser/_details/protectyou-claims-documents-test")
                    .uploadedByUser(claim.getOwnerUser())
                    .uploadedAt(Instant.now())
                    .build();
            documentsByClaim.computeIfAbsent(claimId, ignored -> new ArrayList<>()).add(doc);
        }
    }
}
