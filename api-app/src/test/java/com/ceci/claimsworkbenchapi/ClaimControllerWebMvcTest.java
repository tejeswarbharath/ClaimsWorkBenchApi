package com.ceci.claimsworkbenchapi;

import com.ceci.claimsworkbenchapi.auth.config.SecurityConfig;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import com.ceci.claimsworkbenchapi.auth.service.CurrentUserProvider;
import com.ceci.claimsworkbenchapi.auth.service.JwtService;
import com.ceci.claimsworkbenchapi.claims.controller.ClaimController;
import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.entity.Market;
import com.ceci.claimsworkbenchapi.claims.entity.MarketReference;
import com.ceci.claimsworkbenchapi.claims.mapper.ClaimMapper;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimAggregateProjection;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimRepository;
import com.ceci.claimsworkbenchapi.claims.repository.MarketReferenceRepository;
import com.ceci.claimsworkbenchapi.claims.service.ClaimService;
import com.ceci.claimsworkbenchapi.common.exception.GlobalExceptionHandler;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.support.DependencyInjectionTestExecutionListener;
import org.springframework.test.context.support.DirtiesContextTestExecutionListener;
import org.springframework.test.context.web.ServletTestExecutionListener;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ClaimController.class)
@ActiveProfiles("test")
@Import({
        SecurityConfig.class,
        GlobalExceptionHandler.class,
        JwtService.class,
        CurrentUserProvider.class,
        ClaimService.class,
        ClaimMapper.class,
        ClaimControllerWebMvcTest.StubConfig.class
})
@TestExecutionListeners(
        listeners = {
                ServletTestExecutionListener.class,
                DependencyInjectionTestExecutionListener.class,
                DirtiesContextTestExecutionListener.class
        },
        mergeMode = TestExecutionListeners.MergeMode.REPLACE_DEFAULTS
)
class ClaimControllerWebMvcTest {

    private static final UUID ADMIN_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID CONTRIBUTOR_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private Map<UUID, Claim> claimStore;

    private String contributorToken;
    private String adminToken;

    @BeforeEach
    void setUp() {
        claimStore.clear();
        contributorToken = jwtService.generateToken(StubConfig.CONTRIBUTOR);
        adminToken = jwtService.generateToken(StubConfig.ADMIN);
    }

    @Test
    void shouldReturn401ApiErrorForUnauthenticatedAndInvalidBearerCallsOnClaimsEndpoints() throws Exception {
        UUID anyId = UUID.randomUUID();

        mockMvc.perform(get("/api/claims"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.timestamp", notNullValue()))
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.error", is("Unauthorized")))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")))
                .andExpect(jsonPath("$.path", is("/api/claims")));

        mockMvc.perform(get("/api/claims/summary"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")))
                .andExpect(jsonPath("$.path", is("/api/claims/summary")));

        mockMvc.perform(get("/api/claims/{id}", anyId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")));

        mockMvc.perform(post("/api/claims")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload("UK", null)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")));

        mockMvc.perform(put("/api/claims/{id}", anyId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token")
                        .header(HttpHeaders.IF_MATCH, "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload("UK", null)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")))
                .andExpect(jsonPath("$.message", is("Invalid or expired authentication token")));
    }

    @Test
    void shouldValidateClaimFieldsOnPostAndReturn400ValidationError() throws Exception {
        mockMvc.perform(post("/api/claims")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "",
                                  "email": "not-an-email",
                                  "market": "UK",
                                  "estimatedTotalRepairCosts": -10.00
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.code", is("VALIDATION_ERROR")))
                .andExpect(jsonPath("$.path", is("/api/claims")))
                .andExpect(jsonPath("$.fieldErrors", hasSize(greaterThanOrEqualTo(3))));
    }

    @Test
    void shouldCreateReadListSummarizeAndUpdateClaimWithStrictOwnerScopingAndEtag() throws Exception {
        MvcResult contributorCreated = mockMvc.perform(post("/api/claims")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload("UK", null)))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, containsString("/api/claims/")))
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""))
                .andExpect(jsonPath("$.ownerUserId", is(CONTRIBUTOR_ID.toString())))
                .andExpect(jsonPath("$.currency", is("GBP")))
                .andExpect(jsonPath("$.status", is("SUBMITTED")))
                .andExpect(jsonPath("$.version", is(0)))
                .andReturn();

        String contributorClaimId = JsonPath.read(contributorCreated.getResponse().getContentAsString(), "$.id");

        MvcResult adminCreated = mockMvc.perform(post("/api/claims")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload("US", "USD")))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""))
                .andExpect(jsonPath("$.ownerUserId", is(ADMIN_ID.toString())))
                .andExpect(jsonPath("$.currency", is("USD")))
                .andReturn();

        String adminOwnClaimId = JsonPath.read(adminCreated.getResponse().getContentAsString(), "$.id");

        // Admin CAN view Contributor claims cleanly (`editableByCurrentUser: true`)
        mockMvc.perform(get("/api/claims/{id}", contributorClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(contributorClaimId)))
                .andExpect(jsonPath("$.editableByCurrentUser", is(true)));

        // Contributor CAN view Admin claims as read-only (`editableByCurrentUser: false`), but cannot edit -> 403
        mockMvc.perform(get("/api/claims/{id}", adminOwnClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(adminOwnClaimId)))
                .andExpect(jsonPath("$.editableByCurrentUser", is(false)));

        mockMvc.perform(put("/api/claims/{id}", adminOwnClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken)
                        .header(HttpHeaders.IF_MATCH, "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload("US", "USD")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)))
                .andExpect(jsonPath("$.code", is("FORBIDDEN")));

        mockMvc.perform(get("/api/claims/{id}", UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status", is(404)))
                .andExpect(jsonPath("$.code", is("RESOURCE_NOT_FOUND")));

        mockMvc.perform(get("/api/claims/{id}", contributorClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""))
                .andExpect(jsonPath("$.id", is(contributorClaimId)));

        mockMvc.perform(get("/api/claims")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken)
                        .param("status", "SUBMITTED")
                        .param("page", "0")
                        .param("size", "10")
                        .param("sort", "createdAt,desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.totalElements", is(2)));

        mockMvc.perform(get("/api/claims/summary")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClaims", is(2)))
                .andExpect(jsonPath("$.openClaimsCount", is(2)))
                .andExpect(jsonPath("$.marketExposures", hasSize(2)));

        // Admin CAN update Contributor's claim cleanly (`ETag` advances to "1")
        mockMvc.perform(put("/api/claims/{id}", contributorClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(HttpHeaders.IF_MATCH, "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload("US", "USD")))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""))
                .andExpect(jsonPath("$.market", is("US")))
                .andExpect(jsonPath("$.currency", is("USD")))
                .andExpect(jsonPath("$.version", is(1)));

        mockMvc.perform(put("/api/claims/{id}", contributorClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken)
                        .header(HttpHeaders.IF_MATCH, "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload("US", "USD")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status", is(409)))
                .andExpect(jsonPath("$.code", is("CONFLICT")));
    }

    @Test
    void shouldEnforceContributorForbiddenEditAdminAnyStatusEditAndValidationRules() throws Exception {
        MvcResult contributorCreated = mockMvc.perform(post("/api/claims")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload("UK", "GBP")))
                .andExpect(status().isCreated())
                .andReturn();

        UUID contributorClaimId = UUID.fromString(
                JsonPath.read(contributorCreated.getResponse().getContentAsString(), "$.id")
        );
        claimStore.get(contributorClaimId).setStatus(ClaimStatus.PENDING_DIRECTOR_APPROVAL);

        mockMvc.perform(put("/api/claims/{id}", contributorClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken)
                        .header(HttpHeaders.IF_MATCH, "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload("UK", "GBP")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)))
                .andExpect(jsonPath("$.code", is("FORBIDDEN")));

        MvcResult adminCreated = mockMvc.perform(post("/api/claims")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload("UK", "GBP")))
                .andExpect(status().isCreated())
                .andReturn();

        UUID adminClaimId = UUID.fromString(
                JsonPath.read(adminCreated.getResponse().getContentAsString(), "$.id")
        );
        claimStore.get(adminClaimId).setStatus(ClaimStatus.PENDING_FINANCE_APPROVAL);

        mockMvc.perform(put("/api/claims/{id}", adminClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(HttpHeaders.IF_MATCH, "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload("US", "USD")))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""))
                .andExpect(jsonPath("$.status", is("PENDING_FINANCE_APPROVAL")))
                .andExpect(jsonPath("$.editableByCurrentUser", is(true)));

        mockMvc.perform(put("/api/claims/{id}", adminClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(HttpHeaders.IF_MATCH, "\"not-numeric\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload("US", "USD")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.code", is("BUSINESS_VALIDATION_ERROR")));

        mockMvc.perform(get("/api/claims")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken)
                        .param("sort", "ownerUser.passwordHash,asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.code", is("BUSINESS_VALIDATION_ERROR")));
    }

    @TestConfiguration
    static class StubConfig {

        static final UserAccount ADMIN = UserAccount.builder()
                .id(ADMIN_ID)
                .name("Aarav Mehta")
                .email("admin@protectyou.insure")
                .passwordHash("hash")
                .role(UserRole.ADMIN)
                .build();

        static final UserAccount CONTRIBUTOR = UserAccount.builder()
                .id(CONTRIBUTOR_ID)
                .name("Maya Lin")
                .email("contributor@protectyou.insure")
                .passwordHash("hash")
                .role(UserRole.CONTRIBUTOR)
                .build();

        @Bean
        Map<UUID, Claim> claimStore() {
            return new ConcurrentHashMap<>();
        }

        @Bean
        ClaimRepository claimRepository(Map<UUID, Claim> claimStore, CurrentUserProvider currentUserProvider) {
            return (ClaimRepository) Proxy.newProxyInstance(
                    ClaimRepository.class.getClassLoader(),
                    new Class<?>[]{ClaimRepository.class},
                    (proxy, method, args) -> {
                        if (method.getDeclaringClass() == Object.class) {
                            return switch (method.getName()) {
                                case "hashCode" -> System.identityHashCode(proxy);
                                case "equals" -> proxy == args[0];
                                case "toString" -> "StubClaimRepository";
                                default -> null;
                            };
                        }
                        return switch (method.getName()) {
                            case "saveAndFlush" -> {
                                Claim claim = (Claim) args[0];
                                Instant now = Instant.now();
                                if (claim.getId() == null) {
                                    claim.setId(UUID.randomUUID());
                                    claim.setVersion(0L);
                                    claim.setCreatedAt(now);
                                    claim.setUpdatedAt(now);
                                } else {
                                    claim.setVersion(claim.getVersion() + 1L);
                                    claim.setUpdatedAt(now);
                                }
                                claimStore.put(claim.getId(), claim);
                                yield claim;
                            }
                            case "findWithDetailsById" -> Optional.ofNullable(claimStore.get((UUID) args[0]));
                            case "findWithDetailsByIdAndOwnerUserId" -> Optional.ofNullable(claimStore.get((UUID) args[0]))
                                    .filter(c -> Objects.equals(c.getOwnerUser().getId(), args[1]));
                            case "findAll" -> {
                                if (args.length == 2 && args[0] instanceof Specification<?> && args[1] instanceof Pageable pageable) {
                                    List<Claim> all = List.copyOf(claimStore.values());
                                    yield new PageImpl<>(all, pageable, all.size());
                                }
                                throw new UnsupportedOperationException("Unexpected findAll");
                            }
                            case "aggregateSummaryAll" -> claimStore.values().stream()
                                    .map(claim -> new ClaimAggregateProjection() {
                                        @Override
                                        public ClaimStatus getStatus() {
                                            return claim.getStatus();
                                        }

                                        @Override
                                        public Market getMarket() {
                                            return claim.getPolicy().getMarket();
                                        }

                                        @Override
                                        public String getCurrency() {
                                            return claim.getPolicy().getCurrency();
                                        }

                                        @Override
                                        public long getClaimCount() {
                                            return 1L;
                                        }

                                        @Override
                                        public BigDecimal getRepairSum() {
                                            return claim.getEstimatedTotalRepairCosts();
                                        }

                                        @Override
                                        public BigDecimal getInsuredSum() {
                                            return claim.getTotalInsuredSum();
                                        }
                                    })
                                    .toList();
                            case "aggregateSummaryByOwnerUserId" -> {
                                UUID ownerId = (UUID) args[0];
                                yield claimStore.values().stream()
                                        .filter(c -> Objects.equals(c.getOwnerUser().getId(), ownerId))
                                        .map(claim -> new ClaimAggregateProjection() {
                                            @Override
                                            public ClaimStatus getStatus() {
                                                return claim.getStatus();
                                            }

                                            @Override
                                            public Market getMarket() {
                                                return claim.getPolicy().getMarket();
                                            }

                                            @Override
                                            public String getCurrency() {
                                                return claim.getPolicy().getCurrency();
                                            }

                                            @Override
                                            public long getClaimCount() {
                                                return 1L;
                                            }

                                            @Override
                                            public BigDecimal getRepairSum() {
                                                return claim.getEstimatedTotalRepairCosts();
                                            }

                                            @Override
                                            public BigDecimal getInsuredSum() {
                                                return claim.getTotalInsuredSum();
                                            }
                                        })
                                        .toList();
                            }
                            default -> throw new UnsupportedOperationException(
                                    "Unexpected ClaimRepository method: " + method.getName()
                            );
                        };
                    }
            );
        }

        @Bean
        UserAccountRepository userAccountRepository() {
            Map<UUID, UserAccount> users = Map.of(ADMIN_ID, ADMIN, CONTRIBUTOR_ID, CONTRIBUTOR);
            return (UserAccountRepository) Proxy.newProxyInstance(
                    UserAccountRepository.class.getClassLoader(),
                    new Class<?>[]{UserAccountRepository.class},
                    (proxy, method, args) -> {
                        if (method.getDeclaringClass() == Object.class) {
                            return switch (method.getName()) {
                                case "hashCode" -> System.identityHashCode(proxy);
                                case "equals" -> proxy == args[0];
                                case "toString" -> "StubUserAccountRepository";
                                default -> null;
                            };
                        }
                        if ("findById".equals(method.getName())) {
                            return Optional.ofNullable(users.get((UUID) args[0]));
                        }
                        throw new UnsupportedOperationException("Unexpected UserAccountRepository method: " + method.getName());
                    }
            );
        }

        @Bean
        MarketReferenceRepository marketReferenceRepository() {
            Map<String, MarketReference> markets = Map.of(
                    "UK", MarketReference.builder().code("UK").name("United Kingdom").region("Europe").currencyCode("GBP").active(true).build(),
                    "US", MarketReference.builder().code("US").name("United States").region("North America").currencyCode("USD").active(true).build()
            );
            return new MarketReferenceRepository() {
                @Override
                public List<MarketReference> findByActiveTrueOrderByCodeAsc() {
                    return List.copyOf(markets.values());
                }

                @Override
                public Optional<MarketReference> findById(String code) {
                    return Optional.ofNullable(markets.get(code));
                }
            };
        }
    }

    private static String validPayload(String market, String currency) {
        String currencyJson = currency == null ? "null" : "\"" + currency + "\"";
        return """
                {
                  "name": "Alice Carter",
                  "email": "alice@example.com",
                  "contactNumber": "+447700900123",
                  "addressLine1": "10 Fleet Street",
                  "addressLine2": "Suite 4",
                  "city": "London",
                  "pinCode": "EC4Y 1AA",
                  "insuranceName": "ProtectYou Motor Shield",
                  "insuranceType": "PLATINUM_TIER",
                  "market": "%s",
                  "currency": %s,
                  "claimingAsset": "CARS",
                  "incidentType": "ROAD_ACCIDENT",
                  "incidentInspectionAuthority": "POLICE",
                  "incidentLocation": "London A40",
                  "settlementType": "CASHLESS_GARAGE_REPAIR",
                  "directorName": "Elena Vance",
                  "directorEmail": "elena@protectyou.insure",
                  "claimAdjusterName": "Samir Patel",
                  "claimAdjusterEmail": "samir@protectyou.insure",
                  "estimatedTotalRepairCosts": 3200.00,
                  "totalInsuredSum": 45000.00,
                  "partnerRepairCompany": "Apex Motors",
                  "repairContactName": "Tom Reed",
                  "repairContactNumber": "+447700900456",
                  "repairContactEmail": "tom@apexmotors.co.uk",
                  "repairCompanyFullAddress": "22 Garage Lane, London"
                }
                """.formatted(market, currencyJson);
    }
}
