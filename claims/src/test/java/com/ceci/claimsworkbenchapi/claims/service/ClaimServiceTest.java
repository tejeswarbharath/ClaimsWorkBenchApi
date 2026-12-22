package com.ceci.claimsworkbenchapi.claims.service;

import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import com.ceci.claimsworkbenchapi.auth.service.CurrentUserProvider;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimCreatedDomainEvent;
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
import com.ceci.claimsworkbenchapi.common.dto.PagedResponse;
import com.ceci.claimsworkbenchapi.common.exception.BusinessValidationException;
import com.ceci.claimsworkbenchapi.common.exception.ConflictException;
import com.ceci.claimsworkbenchapi.common.exception.ForbiddenOperationException;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClaimServiceTest {

    private static final UUID CONTRIBUTOR_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID ADMIN_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private UserAccount contributor;
    private UserAccount admin;
    private Map<UUID, Claim> store;
    private List<ClaimAggregateProjection> aggregateRows;
    private List<Object> publishedEvents;
    private Pageable lastCapturedPageable;
    private boolean aggregatedAllCalled;
    private boolean simulateOptimisticLockConflictOnUpdate;
    private ClaimService claimService;

    @BeforeEach
    void setUp() {
        contributor = UserAccount.builder()
                .id(CONTRIBUTOR_ID)
                .name("Maya Lin")
                .email("contributor@protectyou.insure")
                .passwordHash("hash")
                .role(UserRole.CONTRIBUTOR)
                .build();
        admin = UserAccount.builder()
                .id(ADMIN_ID)
                .name("Aarav Mehta")
                .email("admin@protectyou.insure")
                .passwordHash("hash")
                .role(UserRole.ADMIN)
                .build();

        store = new LinkedHashMap<>();
        aggregateRows = new ArrayList<>();
        publishedEvents = new ArrayList<>();

        ClaimRepository claimRepo = stubClaimRepository();
        UserAccountRepository userRepo = stubUserRepository(Map.of(CONTRIBUTOR_ID, contributor, ADMIN_ID, admin));
        MarketReferenceRepository marketRepo = stubMarketRepository();

        claimService = new ClaimService(
                claimRepo,
                userRepo,
                marketRepo,
                new ClaimMapper(),
                new CurrentUserProvider(),
                publishedEvents::add
        );

        authenticateAs(contributor);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldCreateClaimResolveCurrencyAndPublishDomainEvent() {
        ClaimDetailResponse created = claimService.createClaim(sampleRequest(Market.UK, null, null));

        assertThat(created.id()).isNotNull();
        assertThat(created.ownerUserId()).isEqualTo(CONTRIBUTOR_ID);
        assertThat(created.name()).isEqualTo("Alice Carter");
        assertThat(created.email()).isEqualTo("alice@example.com");
        assertThat(created.contactNumber()).isEqualTo("+447700900123");
        assertThat(created.addressLine1()).isEqualTo("10 Fleet Street");
        assertThat(created.addressLine2()).isEqualTo("Suite 4");
        assertThat(created.city()).isEqualTo("London");
        assertThat(created.pinCode()).isEqualTo("EC4Y 1AA");
        assertThat(created.insuranceName()).isEqualTo("ProtectYou Motor Shield");
        assertThat(created.insuranceType()).isEqualTo(InsuranceTier.PLATINUM_TIER);
        assertThat(created.market()).isEqualTo(Market.UK);
        assertThat(created.currency()).isEqualTo("GBP");
        assertThat(created.claimingAsset()).isEqualTo(ClaimingAsset.CARS);
        assertThat(created.incidentType()).isEqualTo(IncidentType.ROAD_ACCIDENT);
        assertThat(created.incidentInspectionAuthority()).isEqualTo(InspectionAuthority.POLICE);
        assertThat(created.incidentLocation()).isEqualTo("London A40");
        assertThat(created.settlementType()).isEqualTo(SettlementType.CASHLESS_GARAGE_REPAIR);
        assertThat(created.directorName()).isEqualTo("Elena Vance");
        assertThat(created.directorEmail()).isEqualTo("elena@protectyou.insure");
        assertThat(created.claimAdjusterName()).isEqualTo("Samir Patel");
        assertThat(created.claimAdjusterEmail()).isEqualTo("samir@protectyou.insure");
        assertThat(created.estimatedTotalRepairCosts()).isEqualByComparingTo("3200.00");
        assertThat(created.totalInsuredSum()).isEqualByComparingTo("45000.00");
        assertThat(created.partnerRepairCompany()).isEqualTo("Apex Motors");
        assertThat(created.repairContactName()).isEqualTo("Tom Reed");
        assertThat(created.repairContactNumber()).isEqualTo("+447700900456");
        assertThat(created.repairContactEmail()).isEqualTo("tom@apexmotors.co.uk");
        assertThat(created.repairCompanyFullAddress()).isEqualTo("22 Garage Lane, London");
        assertThat(created.status()).isEqualTo(ClaimStatus.SUBMITTED);
        assertThat(created.statusDisplayName()).isEqualTo("Submitted");
        assertThat(created.version()).isEqualTo(0L);
        assertThat(created.editableByCurrentUser()).isTrue();

        assertThat(publishedEvents).hasSize(1);
        ClaimCreatedDomainEvent event = (ClaimCreatedDomainEvent) publishedEvents.getFirst();
        assertThat(event.claimId()).isEqualTo(created.id());
        assertThat(event.actorUserId()).isEqualTo(CONTRIBUTOR_ID);
        assertThat(event.comment()).isEqualTo("Claim submitted");
    }

    @Test
    void shouldRejectMismatchedCurrencyOrInactiveMarket() {
        assertThatThrownBy(() -> claimService.createClaim(sampleRequest(Market.UK, "USD", null)))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("GBP");

        assertThatThrownBy(() -> claimService.createClaim(sampleRequest(Market.AU, "AUD", null)))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("inactive");
    }

    @Test
    void shouldAllowMutualReadBetweenAdminAndContributorAndRestrictContributorFromEditingAdminClaims() {
        ClaimDetailResponse contributorClaim = claimService.createClaim(sampleRequest(Market.US, "usd", null));

        authenticateAs(admin);
        ClaimDetailResponse adminView = claimService.getClaim(contributorClaim.id());
        assertThat(adminView.id()).isEqualTo(contributorClaim.id());
        assertThat(adminView.editableByCurrentUser()).isTrue();

        ClaimDetailResponse adminEdited = claimService.updateClaim(
                contributorClaim.id(),
                sampleRequest(Market.UK, "GBP", 0L),
                "\"0\""
        );
        assertThat(adminEdited.market()).isEqualTo(Market.UK);
        assertThat(adminEdited.version()).isEqualTo(1L);

        Claim adminOwnClaim = persistExistingClaim(admin, ClaimStatus.SUBMITTED, 0L);

        authenticateAs(contributor);
        ClaimDetailResponse contributorViewingAdmin = claimService.getClaim(adminOwnClaim.getId());
        assertThat(contributorViewingAdmin.ownerUserId()).isEqualTo(ADMIN_ID);
        assertThat(contributorViewingAdmin.editableByCurrentUser()).isFalse();

        assertThatThrownBy(() -> claimService.updateClaim(
                adminOwnClaim.getId(),
                sampleRequest(Market.US, "USD", 0L),
                "\"0\""
        ))
                .isInstanceOf(ForbiddenOperationException.class);

        assertThatThrownBy(() -> claimService.getClaim(UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void shouldEnforceRoleAndStatusEditRulesForContributorVsAdmin() {
        Claim contributorClaim = persistExistingClaim(contributor, ClaimStatus.SUBMITTED, 2L);
        Claim adminClaim = persistExistingClaim(admin, ClaimStatus.SUBMITTED, 2L);

        authenticateAs(contributor);
        for (ClaimStatus status : ClaimStatus.values()) {
            contributorClaim.setStatus(status);
            if (status == ClaimStatus.SUBMITTED) {
                ClaimDetailResponse updated = claimService.updateClaim(
                        contributorClaim.getId(),
                        sampleRequest(Market.UK, "GBP", null),
                        String.valueOf(contributorClaim.getVersion())
                );
                assertThat(updated.editableByCurrentUser()).isTrue();
            } else {
                assertThatThrownBy(() -> claimService.updateClaim(
                        contributorClaim.getId(),
                        sampleRequest(Market.UK, "GBP", null),
                        "\"" + contributorClaim.getVersion() + "\""
                ))
                        .isInstanceOf(ForbiddenOperationException.class);
            }
        }

        authenticateAs(admin);
        for (ClaimStatus status : ClaimStatus.values()) {
            adminClaim.setStatus(status);
            long expectedNextVersion = adminClaim.getVersion() + 1L;
            ClaimDetailResponse updated = claimService.updateClaim(
                    adminClaim.getId(),
                    sampleRequest(Market.EU, "EUR", null),
                    "\"" + adminClaim.getVersion() + "\""
            );
            assertThat(updated.market()).isEqualTo(Market.EU);
            assertThat(updated.currency()).isEqualTo("EUR");
            assertThat(updated.version()).isEqualTo(expectedNextVersion);
            assertThat(updated.editableByCurrentUser()).isTrue();
        }
    }

    @Test
    void shouldEnforceIfMatchAndVersionOptimisticLocking() {
        ClaimDetailResponse created = claimService.createClaim(sampleRequest(Market.US, "USD", null));

        assertThatThrownBy(() -> claimService.updateClaim(
                created.id(),
                sampleRequest(Market.US, "USD", null),
                "\"not-a-version\""
        ))
                .isInstanceOf(BusinessValidationException.class);

        assertThatThrownBy(() -> claimService.updateClaim(
                created.id(),
                sampleRequest(Market.US, "USD", 0L),
                "\"1\""
        ))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("does not match");

        assertThatThrownBy(() -> claimService.updateClaim(
                created.id(),
                sampleRequest(Market.US, "USD", null),
                null
        ))
                .isInstanceOf(BusinessValidationException.class);

        assertThatThrownBy(() -> claimService.updateClaim(
                created.id(),
                sampleRequest(Market.US, "USD", null),
                "\"5\""
        ))
                .isInstanceOf(ConflictException.class);

        ClaimDetailResponse updatedWithBodyVersion = claimService.updateClaim(
                created.id(),
                sampleRequest(Market.IN, "INR", 0L),
                null
        );
        assertThat(updatedWithBodyVersion.version()).isEqualTo(1L);
        assertThat(updatedWithBodyVersion.currency()).isEqualTo("INR");

        simulateOptimisticLockConflictOnUpdate = true;
        assertThatThrownBy(() -> claimService.updateClaim(
                created.id(),
                sampleRequest(Market.SG, "SGD", null),
                "1"
        ))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("concurrently");
    }

    @Test
    void shouldValidateSortWhitelistAndReturnScopedPagedSummary() {
        persistExistingClaim(contributor, ClaimStatus.SUBMITTED, 0L);
        persistExistingClaim(admin, ClaimStatus.SUBMITTED, 0L);

        assertThatThrownBy(() -> claimService.listClaims(
                null,
                null,
                null,
                null,
                null,
                PageRequest.of(0, 10, Sort.by("ownerUser.passwordHash"))
        ))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Unsupported sort field");

        assertThatThrownBy(() -> claimService.listClaims(
                null,
                null,
                null,
                null,
                null,
                PageRequest.of(0, 101)
        ))
                .isInstanceOf(BusinessValidationException.class);

        PagedResponse<ClaimSummaryItemDto> page = claimService.listClaims(
                "alice",
                ClaimStatus.SUBMITTED,
                Market.UK,
                ClaimingAsset.CARS,
                "adjuster",
                PageRequest.of(0, 10, Sort.by(Sort.Order.asc("market"), Sort.Order.desc("claimantName")))
        );

        assertThat(page.content()).hasSize(2);
        assertThat(page.content().getFirst().claimantName()).isEqualTo("Alice Carter");
        assertThat(lastCapturedPageable.getSort().getOrderFor("policy.market")).isNotNull();
        assertThat(lastCapturedPageable.getSort().getOrderFor("claimant.name")).isNotNull();
    }

    @Test
    void shouldAggregateDashboardCountsAndOpenMarketExposureFromProjection() {
        aggregateRows.addAll(List.of(
                projection(ClaimStatus.SUBMITTED, Market.UK, "GBP", 2L, "1500.00", "25000.00"),
                projection(ClaimStatus.PENDING_DIRECTOR_APPROVAL, Market.UK, "GBP", 1L, "500.00", "10000.00"),
                projection(ClaimStatus.CUSTOMER_CLAIM_PENDING, Market.US, "USD", 1L, "3000.00", "50000.00"),
                projection(ClaimStatus.DENIED, Market.US, "USD", 3L, "9999.00", "90000.00"),
                projection(ClaimStatus.CUSTOMER_CLAIM_SUCCESSFUL, Market.EU, "EUR", 2L, "4000.00", "40000.00")
        ));

        DashboardSummaryResponse summary = claimService.getDashboardSummary();

        assertThat(aggregatedAllCalled).isTrue();
        assertThat(summary.totalClaims()).isEqualTo(9L);
        assertThat(summary.openClaimsCount()).isEqualTo(4L);
        assertThat(summary.deniedClaimsCount()).isEqualTo(3L);
        assertThat(summary.completedClaimsCount()).isEqualTo(2L);
        assertThat(summary.openEstimatedRepairCosts()).isEqualByComparingTo("5000.00");
        assertThat(summary.openTotalInsuredSum()).isEqualByComparingTo("85000.00");
        assertThat(summary.marketExposures()).hasSize(2);
        assertThat(summary.marketExposures().get(0).market()).isEqualTo(Market.UK);
        assertThat(summary.marketExposures().get(0).openClaimCount()).isEqualTo(3L);
        assertThat(summary.marketExposures().get(0).estimatedRepairCosts()).isEqualByComparingTo("2000.00");
        assertThat(summary.marketExposures().get(1).market()).isEqualTo(Market.US);
        assertThat(summary.marketExposures().get(1).openClaimCount()).isEqualTo(1L);

        aggregateRows.clear();
        aggregatedAllCalled = false;
        authenticateAs(admin);
        DashboardSummaryResponse emptySummary = claimService.getDashboardSummary();
        assertThat(aggregatedAllCalled).isTrue();
        assertThat(emptySummary.totalClaims()).isZero();
        assertThat(emptySummary.openClaimsCount()).isZero();
        assertThat(emptySummary.openEstimatedRepairCosts()).isEqualByComparingTo("0");
        assertThat(emptySummary.openTotalInsuredSum()).isEqualByComparingTo("0");
        assertThat(emptySummary.marketExposures()).isEmpty();
    }

    private Claim persistExistingClaim(UserAccount owner, ClaimStatus status, long version) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        Claim claim = Claim.builder()
                .id(id)
                .ownerUser(owner)
                .claimant(Claimant.builder()
                        .id(UUID.randomUUID())
                        .name("Alice Carter")
                        .email("alice@example.com")
                        .contactNumber("+447700900123")
                        .addressLine1("10 Fleet Street")
                        .city("London")
                        .pinCode("EC4Y 1AA")
                        .createdAt(now)
                        .updatedAt(now)
                        .build())
                .policy(Policy.builder()
                        .id(UUID.randomUUID())
                        .insuranceName("ProtectYou Motor Shield")
                        .insuranceType(InsuranceTier.PLATINUM_TIER)
                        .market(Market.UK)
                        .currency("GBP")
                        .totalInsuredSum(new BigDecimal("45000.00"))
                        .createdAt(now)
                        .updatedAt(now)
                        .build())
                .claimingAsset(ClaimingAsset.CARS)
                .incidentType(IncidentType.ROAD_ACCIDENT)
                .incidentInspectionAuthority(InspectionAuthority.POLICE)
                .incidentLocation("London A40")
                .settlementType(SettlementType.CASHLESS_GARAGE_REPAIR)
                .directorName("Elena Vance")
                .directorEmail("elena@protectyou.insure")
                .claimAdjusterName("Samir Patel")
                .claimAdjusterEmail("samir@protectyou.insure")
                .estimatedTotalRepairCosts(new BigDecimal("3200.00"))
                .totalInsuredSum(new BigDecimal("45000.00"))
                .partnerRepairCompany("Apex Motors")
                .repairContactName("Tom Reed")
                .repairContactNumber("+447700900456")
                .repairContactEmail("tom@apexmotors.co.uk")
                .repairCompanyFullAddress("22 Garage Lane, London")
                .status(status)
                .version(version)
                .createdAt(now)
                .updatedAt(now)
                .build();
        store.put(id, claim);
        return claim;
    }

    private static ClaimUpsertRequest sampleRequest(Market market, String currency, Long version) {
        return new ClaimUpsertRequest(
                "Alice Carter",
                "alice@example.com",
                "+447700900123",
                "10 Fleet Street",
                "Suite 4",
                "London",
                "EC4Y 1AA",
                "ProtectYou Motor Shield",
                InsuranceTier.PLATINUM_TIER,
                market,
                currency,
                ClaimingAsset.CARS,
                IncidentType.ROAD_ACCIDENT,
                InspectionAuthority.POLICE,
                "London A40",
                SettlementType.CASHLESS_GARAGE_REPAIR,
                "Elena Vance",
                "elena@protectyou.insure",
                "Samir Patel",
                "samir@protectyou.insure",
                new BigDecimal("3200.00"),
                new BigDecimal("45000.00"),
                "Apex Motors",
                "Tom Reed",
                "+447700900456",
                "tom@apexmotors.co.uk",
                "22 Garage Lane, London",
                version
        );
    }

    private static void authenticateAs(UserAccount account) {
        AuthenticatedUser principal = new AuthenticatedUser(
                account.getId(),
                account.getName(),
                account.getEmail(),
                account.getRole(),
                account.getAvatarUrl()
        );
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of())
        );
    }

    private static ClaimAggregateProjection projection(
            ClaimStatus status,
            Market market,
            String currency,
            long count,
            String repair,
            String insured
    ) {
        return new ClaimAggregateProjection() {
            @Override
            public ClaimStatus getStatus() {
                return status;
            }

            @Override
            public Market getMarket() {
                return market;
            }

            @Override
            public String getCurrency() {
                return currency;
            }

            @Override
            public long getClaimCount() {
                return count;
            }

            @Override
            public BigDecimal getRepairSum() {
                return new BigDecimal(repair);
            }

            @Override
            public BigDecimal getInsuredSum() {
                return new BigDecimal(insured);
            }
        };
    }

    private ClaimRepository stubClaimRepository() {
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
                                if (simulateOptimisticLockConflictOnUpdate) {
                                    throw new ObjectOptimisticLockingFailureException(Claim.class, claim.getId());
                                }
                                claim.setVersion(claim.getVersion() + 1L);
                                claim.setUpdatedAt(now);
                            }
                            store.put(claim.getId(), claim);
                            yield claim;
                        }
                        case "findWithDetailsById" -> Optional.ofNullable(store.get((UUID) args[0]));
                        case "findWithDetailsByIdAndOwnerUserId" -> {
                            UUID claimId = (UUID) args[0];
                            UUID ownerId = (UUID) args[1];
                            yield Optional.ofNullable(store.get(claimId))
                                    .filter(c -> Objects.equals(c.getOwnerUser().getId(), ownerId));
                        }
                        case "findAll" -> {
                            if (args.length == 2 && args[0] instanceof Specification<?> && args[1] instanceof Pageable pageable) {
                                lastCapturedPageable = pageable;
                                List<Claim> all = new ArrayList<>(store.values());
                                yield new PageImpl<>(all, pageable, all.size());
                            }
                            throw new UnsupportedOperationException("Unexpected findAll signature");
                        }
                        case "aggregateSummaryAll" -> {
                            aggregatedAllCalled = true;
                            yield aggregateRows;
                        }
                        case "aggregateSummaryByOwnerUserId" -> {
                            aggregatedAllCalled = true;
                            yield aggregateRows;
                        }
                        default -> throw new UnsupportedOperationException(
                                "Unexpected ClaimRepository method: " + method.getName()
                        );
                    };
                }
        );
    }

    private static UserAccountRepository stubUserRepository(Map<UUID, UserAccount> users) {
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

    private static MarketReferenceRepository stubMarketRepository() {
        Map<String, MarketReference> markets = Map.of(
                "US", MarketReference.builder().code("US").name("United States").region("North America").currencyCode("USD").active(true).build(),
                "UK", MarketReference.builder().code("UK").name("United Kingdom").region("Europe").currencyCode("GBP").active(true).build(),
                "EU", MarketReference.builder().code("EU").name("European Union").region("Europe").currencyCode("EUR").active(true).build(),
                "IN", MarketReference.builder().code("IN").name("India").region("Asia Pacific").currencyCode("INR").active(true).build(),
                "SG", MarketReference.builder().code("SG").name("Singapore").region("Asia Pacific").currencyCode("SGD").active(true).build(),
                "AU", MarketReference.builder().code("AU").name("Australia").region("Asia Pacific").currencyCode("AUD").active(false).build()
        );
        return new MarketReferenceRepository() {
            @Override
            public List<MarketReference> findByActiveTrueOrderByCodeAsc() {
                return markets.values().stream().filter(MarketReference::isActive).toList();
            }

            @Override
            public Optional<MarketReference> findById(String code) {
                return Optional.ofNullable(markets.get(code));
            }
        };
    }
}
