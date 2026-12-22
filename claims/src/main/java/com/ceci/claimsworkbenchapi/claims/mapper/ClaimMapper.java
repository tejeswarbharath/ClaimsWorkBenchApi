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
import com.ceci.claimsworkbenchapi.claims.entity.Policy;
import com.ceci.claimsworkbenchapi.common.dto.PagedResponse;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.UUID;

@Component
public class ClaimMapper {

    public Claimant toClaimant(ClaimUpsertRequest request) {
        Claimant claimant = Claimant.builder()
                .name(request.name().trim())
                .email(request.email().trim())
                .contactNumber(request.contactNumber().trim())
                .addressLine1(request.addressLine1().trim())
                .addressLine2(trimToNull(request.addressLine2()))
                .city(request.city().trim())
                .pinCode(request.pinCode().trim())
                .build();
        return claimant;
    }

    public void updateClaimant(Claimant claimant, ClaimUpsertRequest request) {
        claimant.setName(request.name().trim());
        claimant.setEmail(request.email().trim());
        claimant.setContactNumber(request.contactNumber().trim());
        claimant.setAddressLine1(request.addressLine1().trim());
        claimant.setAddressLine2(trimToNull(request.addressLine2()));
        claimant.setCity(request.city().trim());
        claimant.setPinCode(request.pinCode().trim());
    }

    public Policy toPolicy(ClaimUpsertRequest request, String resolvedCurrency) {
        return Policy.builder()
                .insuranceName(request.insuranceName().trim())
                .insuranceType(request.insuranceType())
                .market(request.market())
                .currency(resolvedCurrency)
                .totalInsuredSum(request.totalInsuredSum())
                .build();
    }

    public void updatePolicy(Policy policy, ClaimUpsertRequest request, String resolvedCurrency) {
        policy.setInsuranceName(request.insuranceName().trim());
        policy.setInsuranceType(request.insuranceType());
        policy.setMarket(request.market());
        policy.setCurrency(resolvedCurrency);
        policy.setTotalInsuredSum(request.totalInsuredSum());
    }

    public Claim toNewClaim(
            ClaimUpsertRequest request,
            UserAccount ownerUser,
            Claimant claimant,
            Policy policy
    ) {
        Claim claim = Claim.builder()
                .ownerUser(ownerUser)
                .claimant(claimant)
                .policy(policy)
                .status(ClaimStatus.SUBMITTED)
                .build();
        applyClaimFields(claim, request);
        return claim;
    }

    public void updateClaimFields(Claim claim, ClaimUpsertRequest request) {
        applyClaimFields(claim, request);
    }

    public ClaimDetailResponse toDetailResponse(Claim claim, AuthenticatedUser currentUser) {
        Claimant claimant = claim.getClaimant();
        Policy policy = claim.getPolicy();
        return new ClaimDetailResponse(
                claim.getId(),
                claim.getOwnerUser().getId(),
                claimant.getName(),
                claimant.getEmail(),
                claimant.getContactNumber(),
                claimant.getAddressLine1(),
                claimant.getAddressLine2(),
                claimant.getCity(),
                claimant.getPinCode(),
                policy.getInsuranceName(),
                policy.getInsuranceType(),
                policy.getMarket(),
                policy.getCurrency(),
                claim.getClaimingAsset(),
                claim.getIncidentType(),
                claim.getIncidentInspectionAuthority(),
                claim.getIncidentLocation(),
                claim.getSettlementType(),
                claim.getDirectorName(),
                claim.getDirectorEmail(),
                claim.getClaimAdjusterName(),
                claim.getClaimAdjusterEmail(),
                claim.getEstimatedTotalRepairCosts(),
                claim.getTotalInsuredSum(),
                claim.getPartnerRepairCompany(),
                claim.getRepairContactName(),
                claim.getRepairContactNumber(),
                claim.getRepairContactEmail(),
                claim.getRepairCompanyFullAddress(),
                claim.getStatus(),
                claim.getStatus().getDisplayName(),
                claim.getDenialReason(),
                claim.getRejectionComment(),
                canEdit(claim, currentUser),
                claim.getVersion(),
                claim.getCreatedAt(),
                claim.getUpdatedAt()
        );
    }

    public ClaimSummaryItemDto toSummaryItem(Claim claim) {
        Claimant claimant = claim.getClaimant();
        Policy policy = claim.getPolicy();
        return new ClaimSummaryItemDto(
                claim.getId(),
                claimant.getName(),
                claimant.getEmail(),
                policy.getInsuranceName(),
                policy.getInsuranceType(),
                policy.getMarket(),
                policy.getCurrency(),
                claim.getClaimingAsset(),
                claim.getIncidentType(),
                claim.getClaimAdjusterName(),
                claim.getClaimAdjusterEmail(),
                claim.getEstimatedTotalRepairCosts(),
                claim.getTotalInsuredSum(),
                claim.getStatus(),
                claim.getStatus().getDisplayName(),
                claim.getVersion(),
                claim.getCreatedAt(),
                claim.getUpdatedAt()
        );
    }

    public PagedResponse<ClaimSummaryItemDto> toPagedResponse(Page<Claim> page) {
        return new PagedResponse<>(
                page.getContent().stream().map(this::toSummaryItem).toList(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isFirst(),
                page.isLast()
        );
    }

    public boolean canEdit(Claim claim, AuthenticatedUser currentUser) {
        if (currentUser == null) {
            return false;
        }
        if (currentUser.role() == UserRole.ADMIN) {
            return true;
        }
        UUID ownerId = claim.getOwnerUser() != null ? claim.getOwnerUser().getId() : null;
        return Objects.equals(ownerId, currentUser.id()) && claim.getStatus() == ClaimStatus.SUBMITTED;
    }

    public boolean canEdit(Claim claim, UserRole role) {
        return role == UserRole.ADMIN || claim.getStatus() == ClaimStatus.SUBMITTED;
    }

    private void applyClaimFields(Claim claim, ClaimUpsertRequest request) {
        claim.setClaimingAsset(request.claimingAsset());
        claim.setIncidentType(request.incidentType());
        claim.setIncidentInspectionAuthority(request.incidentInspectionAuthority());
        claim.setIncidentLocation(request.incidentLocation().trim());
        claim.setSettlementType(request.settlementType());
        claim.setDirectorName(request.directorName().trim());
        claim.setDirectorEmail(request.directorEmail().trim());
        claim.setClaimAdjusterName(request.claimAdjusterName().trim());
        claim.setClaimAdjusterEmail(request.claimAdjusterEmail().trim());
        claim.setEstimatedTotalRepairCosts(request.estimatedTotalRepairCosts());
        claim.setTotalInsuredSum(request.totalInsuredSum());
        claim.setPartnerRepairCompany(request.partnerRepairCompany().trim());
        claim.setRepairContactName(request.repairContactName().trim());
        claim.setRepairContactNumber(request.repairContactNumber().trim());
        claim.setRepairContactEmail(request.repairContactEmail().trim());
        claim.setRepairCompanyFullAddress(request.repairCompanyFullAddress().trim());
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
