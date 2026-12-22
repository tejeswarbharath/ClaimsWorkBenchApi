package com.ceci.claimsworkbenchapi.claims.mapper;

import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimDetailResponse;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimSummaryItemDto;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimUpsertRequest;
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
import com.ceci.claimsworkbenchapi.common.dto.PagedResponse;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ClaimMapperTest {

    private final ClaimMapper mapper = new ClaimMapper();

    @Test
    void shouldMapAll25FieldsTrimmedAndNormalizeBlankAddressLine2OnCreateAndDetailResponse() {
        UUID ownerId = UUID.randomUUID();
        UUID claimId = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-12-20T10:00:00Z");
        Instant updatedAt = Instant.parse("2026-12-20T11:00:00Z");

        UserAccount owner = UserAccount.builder()
                .id(ownerId)
                .name("Maya Lin")
                .email("contributor@protectyou.insure")
                .passwordHash("hash")
                .role(UserRole.CONTRIBUTOR)
                .build();

        ClaimUpsertRequest request = new ClaimUpsertRequest(
                "  Alice Carter  ",
                "  alice@example.com ",
                " +447700900123 ",
                " 10 Fleet Street ",
                "   ",
                " London ",
                " EC4Y 1AA ",
                " ProtectYou Motor Shield ",
                InsuranceTier.PLATINUM_TIER,
                Market.UK,
                "gbp",
                ClaimingAsset.CARS,
                IncidentType.ROAD_ACCIDENT,
                InspectionAuthority.POLICE,
                " London A40 ",
                SettlementType.CASHLESS_GARAGE_REPAIR,
                " Elena Vance ",
                " elena@protectyou.insure ",
                " Samir Patel ",
                " samir@protectyou.insure ",
                new BigDecimal("3200.00"),
                new BigDecimal("45000.00"),
                " Apex Motors ",
                " Tom Reed ",
                " +447700900456 ",
                " tom@apexmotors.co.uk ",
                " 22 Garage Lane, London ",
                null
        );

        Claimant claimant = mapper.toClaimant(request);
        Policy policy = mapper.toPolicy(request, "GBP");
        Claim claim = mapper.toNewClaim(request, owner, claimant, policy);
        claim.setId(claimId);
        claim.setVersion(0L);
        claim.setCreatedAt(createdAt);
        claim.setUpdatedAt(updatedAt);

        AuthenticatedUser currentUser = new AuthenticatedUser(
                ownerId,
                "Maya Lin",
                "contributor@protectyou.insure",
                UserRole.CONTRIBUTOR,
                null
        );

        ClaimDetailResponse detail = mapper.toDetailResponse(claim, currentUser);

        assertThat(detail.id()).isEqualTo(claimId);
        assertThat(detail.ownerUserId()).isEqualTo(ownerId);
        assertThat(detail.name()).isEqualTo("Alice Carter");
        assertThat(detail.email()).isEqualTo("alice@example.com");
        assertThat(detail.contactNumber()).isEqualTo("+447700900123");
        assertThat(detail.addressLine1()).isEqualTo("10 Fleet Street");
        assertThat(detail.addressLine2()).isNull();
        assertThat(detail.city()).isEqualTo("London");
        assertThat(detail.pinCode()).isEqualTo("EC4Y 1AA");
        assertThat(detail.insuranceName()).isEqualTo("ProtectYou Motor Shield");
        assertThat(detail.insuranceType()).isEqualTo(InsuranceTier.PLATINUM_TIER);
        assertThat(detail.market()).isEqualTo(Market.UK);
        assertThat(detail.currency()).isEqualTo("GBP");
        assertThat(detail.claimingAsset()).isEqualTo(ClaimingAsset.CARS);
        assertThat(detail.incidentType()).isEqualTo(IncidentType.ROAD_ACCIDENT);
        assertThat(detail.incidentInspectionAuthority()).isEqualTo(InspectionAuthority.POLICE);
        assertThat(detail.incidentLocation()).isEqualTo("London A40");
        assertThat(detail.settlementType()).isEqualTo(SettlementType.CASHLESS_GARAGE_REPAIR);
        assertThat(detail.directorName()).isEqualTo("Elena Vance");
        assertThat(detail.directorEmail()).isEqualTo("elena@protectyou.insure");
        assertThat(detail.claimAdjusterName()).isEqualTo("Samir Patel");
        assertThat(detail.claimAdjusterEmail()).isEqualTo("samir@protectyou.insure");
        assertThat(detail.estimatedTotalRepairCosts()).isEqualByComparingTo("3200.00");
        assertThat(detail.totalInsuredSum()).isEqualByComparingTo("45000.00");
        assertThat(detail.partnerRepairCompany()).isEqualTo("Apex Motors");
        assertThat(detail.repairContactName()).isEqualTo("Tom Reed");
        assertThat(detail.repairContactNumber()).isEqualTo("+447700900456");
        assertThat(detail.repairContactEmail()).isEqualTo("tom@apexmotors.co.uk");
        assertThat(detail.repairCompanyFullAddress()).isEqualTo("22 Garage Lane, London");
        assertThat(detail.status()).isEqualTo(ClaimStatus.SUBMITTED);
        assertThat(detail.statusDisplayName()).isEqualTo("Submitted");
        assertThat(detail.editableByCurrentUser()).isTrue();
        assertThat(detail.version()).isEqualTo(0L);
        assertThat(detail.createdAt()).isEqualTo(createdAt);
        assertThat(detail.updatedAt()).isEqualTo(updatedAt);
    }

    @Test
    void shouldUpdateClaimantPolicyAndFieldsWhilePreservingStatusAndAuditMetadata() {
        UserAccount owner = UserAccount.builder()
                .id(UUID.randomUUID())
                .name("Aarav Mehta")
                .email("admin@protectyou.insure")
                .passwordHash("hash")
                .role(UserRole.ADMIN)
                .build();

        Claimant claimant = Claimant.builder()
                .name("Old Name")
                .email("old@example.com")
                .contactNumber("111")
                .addressLine1("Old St")
                .addressLine2("Old Apt")
                .city("Old City")
                .pinCode("00000")
                .build();
        Policy policy = Policy.builder()
                .insuranceName("Old Policy")
                .insuranceType(InsuranceTier.GOLD_TIER)
                .market(Market.US)
                .currency("USD")
                .totalInsuredSum(new BigDecimal("10000.00"))
                .build();
        Claim claim = Claim.builder()
                .id(UUID.randomUUID())
                .ownerUser(owner)
                .claimant(claimant)
                .policy(policy)
                .status(ClaimStatus.DENIED)
                .denialReason("Policy lapsed")
                .rejectionComment("Reviewed")
                .version(4L)
                .build();

        ClaimUpsertRequest update = new ClaimUpsertRequest(
                "Updated Name",
                "updated@example.com",
                "+6591234567",
                "1 Marina Blvd",
                "Floor 12",
                "Singapore",
                "018989",
                "ProtectYou Property Titanium",
                InsuranceTier.TITANIUM_TIER,
                Market.SG,
                null,
                ClaimingAsset.OFFICES,
                IncidentType.FLOOD_DAMAGE,
                InspectionAuthority.OTHER_OFFICIALS,
                "Marina Bay",
                SettlementType.REPAIR_COSTS,
                "Director SG",
                "dir.sg@protectyou.insure",
                "Adjuster SG",
                "adj.sg@protectyou.insure",
                new BigDecimal("12500.00"),
                new BigDecimal("250000.00"),
                "SG Restoration",
                "Lee Wei",
                "+6598765432",
                "lee@sgrestoration.sg",
                "88 Tech Park, Singapore",
                4L
        );

        mapper.updateClaimant(claimant, update);
        mapper.updatePolicy(policy, update, "SGD");
        mapper.updateClaimFields(claim, update);

        assertThat(claimant.getName()).isEqualTo("Updated Name");
        assertThat(claimant.getAddressLine2()).isEqualTo("Floor 12");
        assertThat(policy.getMarket()).isEqualTo(Market.SG);
        assertThat(policy.getCurrency()).isEqualTo("SGD");
        assertThat(claim.getClaimingAsset()).isEqualTo(ClaimingAsset.OFFICES);
        assertThat(claim.getStatus()).isEqualTo(ClaimStatus.DENIED);
        assertThat(claim.getDenialReason()).isEqualTo("Policy lapsed");
        assertThat(claim.getRejectionComment()).isEqualTo("Reviewed");
    }

    @Test
    void shouldMapSummaryItemPagedResponseAndCanEditAcrossAllStatuses() {
        Claimant claimant = Claimant.builder()
                .name("Alice Carter")
                .email("alice@example.com")
                .contactNumber("+44123")
                .addressLine1("10 Fleet St")
                .city("London")
                .pinCode("EC4Y")
                .build();
        Policy policy = Policy.builder()
                .insuranceName("ProtectYou Motor")
                .insuranceType(InsuranceTier.GOLD_TIER)
                .market(Market.UK)
                .currency("GBP")
                .totalInsuredSum(new BigDecimal("25000.00"))
                .build();
        Claim claim = Claim.builder()
                .id(UUID.randomUUID())
                .claimant(claimant)
                .policy(policy)
                .claimingAsset(ClaimingAsset.CARS)
                .incidentType(IncidentType.VEHICLE_THEFT)
                .claimAdjusterName("Samir Patel")
                .claimAdjusterEmail("samir@protectyou.insure")
                .estimatedTotalRepairCosts(new BigDecimal("5000.00"))
                .totalInsuredSum(new BigDecimal("25000.00"))
                .status(ClaimStatus.SUBMITTED)
                .version(1L)
                .build();

        PagedResponse<ClaimSummaryItemDto> paged = mapper.toPagedResponse(
                new PageImpl<>(List.of(claim), PageRequest.of(0, 20), 1)
        );
        assertThat(paged.content()).hasSize(1);
        ClaimSummaryItemDto summary = paged.content().getFirst();
        assertThat(summary.claimantName()).isEqualTo("Alice Carter");
        assertThat(summary.market()).isEqualTo(Market.UK);
        assertThat(summary.currency()).isEqualTo("GBP");
        assertThat(summary.statusDisplayName()).isEqualTo("Submitted");
        assertThat(paged.totalElements()).isEqualTo(1L);
        assertThat(paged.first()).isTrue();
        assertThat(paged.last()).isTrue();

        for (ClaimStatus status : ClaimStatus.values()) {
            claim.setStatus(status);
            assertThat(mapper.canEdit(claim, UserRole.ADMIN)).isTrue();
            assertThat(mapper.canEdit(claim, UserRole.CONTRIBUTOR))
                    .isEqualTo(status == ClaimStatus.SUBMITTED);
        }

        UUID contributorOwnerId = UUID.randomUUID();
        UUID otherContributorId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UserAccount contributorOwner = UserAccount.builder().id(contributorOwnerId).role(UserRole.CONTRIBUTOR).build();
        claim.setOwnerUser(contributorOwner);

        AuthenticatedUser ownerPrincipal = new AuthenticatedUser(
                contributorOwnerId, "Maya", "maya@protectyou.insure", UserRole.CONTRIBUTOR, null
        );
        AuthenticatedUser otherContributor = new AuthenticatedUser(
                otherContributorId, "Peer", "peer@protectyou.insure", UserRole.CONTRIBUTOR, null
        );
        AuthenticatedUser adminPrincipal = new AuthenticatedUser(
                adminId, "Aarav", "admin@protectyou.insure", UserRole.ADMIN, null
        );

        for (ClaimStatus status : ClaimStatus.values()) {
            claim.setStatus(status);
            assertThat(mapper.canEdit(claim, adminPrincipal)).isTrue();
            assertThat(mapper.canEdit(claim, ownerPrincipal)).isEqualTo(status == ClaimStatus.SUBMITTED);
            assertThat(mapper.canEdit(claim, otherContributor)).isFalse();
        }
    }
}
