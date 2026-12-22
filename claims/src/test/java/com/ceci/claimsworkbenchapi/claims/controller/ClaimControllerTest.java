package com.ceci.claimsworkbenchapi.claims.controller;

import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import com.ceci.claimsworkbenchapi.auth.service.CurrentUserProvider;
import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.entity.MarketReference;
import com.ceci.claimsworkbenchapi.claims.mapper.ClaimMapper;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimAggregateProjection;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimRepository;
import com.ceci.claimsworkbenchapi.claims.repository.MarketReferenceRepository;
import com.ceci.claimsworkbenchapi.claims.service.ClaimService;
import com.ceci.claimsworkbenchapi.common.exception.GlobalExceptionHandler;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ClaimControllerTest {

    private static final UUID USER_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private MockMvc mockMvc;
    private Map<UUID, Claim> store;

    @BeforeEach
    void setUp() {
        store = new LinkedHashMap<>();
        UserAccount contributor = UserAccount.builder()
                .id(USER_ID)
                .name("Maya Lin")
                .email("contributor@protectyou.insure")
                .passwordHash("hash")
                .role(UserRole.CONTRIBUTOR)
                .build();

        ClaimRepository claimRepo = stubClaimRepo();
        UserAccountRepository userRepo = stubUserRepo(contributor);
        MarketReferenceRepository marketRepo = stubMarketRepo();

        ClaimService service = new ClaimService(
                claimRepo,
                userRepo,
                marketRepo,
                new ClaimMapper(),
                new CurrentUserProvider(),
                event -> {
                }
        );

        mockMvc = MockMvcBuilders.standaloneSetup(new ClaimController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .build();

        AuthenticatedUser principal = new AuthenticatedUser(
                USER_ID,
                contributor.getName(),
                contributor.getEmail(),
                contributor.getRole(),
                null
        );
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of())
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldCreateReadListSummarizeAndUpdateClaimWithEtag() throws Exception {
        MvcResult createResult = mockMvc.perform(post("/api/claims")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload("UK", null, null)))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, containsString("/api/claims/")))
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""))
                .andExpect(jsonPath("$.currency", is("GBP")))
                .andExpect(jsonPath("$.status", is("SUBMITTED")))
                .andExpect(jsonPath("$.version", is(0)))
                .andReturn();

        String claimId = JsonPath.read(createResult.getResponse().getContentAsString(), "$.id");

        mockMvc.perform(get("/api/claims/{id}", claimId))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""))
                .andExpect(jsonPath("$.id", is(claimId)));

        mockMvc.perform(get("/api/claims")
                        .param("search", "Alice")
                        .param("status", "SUBMITTED")
                        .param("market", "UK")
                        .param("page", "0")
                        .param("size", "10")
                        .param("sort", "createdAt,desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].id", is(claimId)));

        mockMvc.perform(get("/api/claims/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClaims", is(1)))
                .andExpect(jsonPath("$.openClaimsCount", is(1)))
                .andExpect(jsonPath("$.marketExposures[0].currency", is("GBP")));

        mockMvc.perform(put("/api/claims/{id}", claimId)
                        .header(HttpHeaders.IF_MATCH, "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload("US", "USD", null)))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""))
                .andExpect(jsonPath("$.market", is("US")))
                .andExpect(jsonPath("$.currency", is("USD")))
                .andExpect(jsonPath("$.version", is(1)));

        mockMvc.perform(put("/api/claims/{id}", claimId)
                        .header(HttpHeaders.IF_MATCH, "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload("US", "USD", null)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("CONFLICT")));
    }

    @Test
    void shouldRejectInvalidSortAndMalformedIfMatchWith400ApiError() throws Exception {
        mockMvc.perform(get("/api/claims").param("sort", "unknownField,asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("BUSINESS_VALIDATION_ERROR")));

        MvcResult createResult = mockMvc.perform(post("/api/claims")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload("UK", "GBP", null)))
                .andExpect(status().isCreated())
                .andReturn();
        String claimId = JsonPath.read(createResult.getResponse().getContentAsString(), "$.id");

        mockMvc.perform(put("/api/claims/{id}", claimId)
                        .header(HttpHeaders.IF_MATCH, "\"abc\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload("UK", "GBP", null)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("BUSINESS_VALIDATION_ERROR")));
    }

    private ClaimRepository stubClaimRepo() {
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
                            store.put(claim.getId(), claim);
                            yield claim;
                        }
                        case "findWithDetailsById" -> Optional.ofNullable(store.get((UUID) args[0]));
                        case "findWithDetailsByIdAndOwnerUserId" -> Optional.ofNullable(store.get((UUID) args[0]))
                                .filter(c -> Objects.equals(c.getOwnerUser().getId(), args[1]));
                        case "findAll" -> {
                            if (args.length == 2 && args[0] instanceof Specification<?> && args[1] instanceof Pageable pageable) {
                                List<Claim> values = List.copyOf(store.values());
                                yield new PageImpl<>(values, pageable, values.size());
                            }
                            throw new UnsupportedOperationException("Unexpected findAll");
                        }
                        case "aggregateSummaryAll", "aggregateSummaryByOwnerUserId" -> store.values().stream()
                                .map(claim -> new ClaimAggregateProjection() {
                                    @Override
                                    public ClaimStatus getStatus() {
                                        return claim.getStatus();
                                    }

                                    @Override
                                    public com.ceci.claimsworkbenchapi.claims.entity.Market getMarket() {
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
                        default -> throw new UnsupportedOperationException("Unexpected method: " + method.getName());
                    };
                }
        );
    }

    private static UserAccountRepository stubUserRepo(UserAccount user) {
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
                        return Objects.equals(user.getId(), args[0]) ? Optional.of(user) : Optional.empty();
                    }
                    throw new UnsupportedOperationException("Unexpected method: " + method.getName());
                }
        );
    }

    private static MarketReferenceRepository stubMarketRepo() {
        Map<String, MarketReference> map = Map.of(
                "UK", MarketReference.builder().code("UK").name("United Kingdom").region("Europe").currencyCode("GBP").active(true).build(),
                "US", MarketReference.builder().code("US").name("United States").region("North America").currencyCode("USD").active(true).build()
        );
        return new MarketReferenceRepository() {
            @Override
            public List<MarketReference> findByActiveTrueOrderByCodeAsc() {
                return List.copyOf(map.values());
            }

            @Override
            public Optional<MarketReference> findById(String code) {
                return Optional.ofNullable(map.get(code));
            }
        };
    }

    private static String validPayload(String market, String currency, Long version) {
        String currencyJson = currency == null ? "null" : "\"" + currency + "\"";
        String versionJson = version == null ? "null" : version.toString();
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
                  "repairCompanyFullAddress": "22 Garage Lane, London",
                  "version": %s
                }
                """.formatted(market, currencyJson, versionJson);
    }
}
