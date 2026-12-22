package com.ceci.claimsworkbenchapi.claims.dto;

import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimingAsset;
import com.ceci.claimsworkbenchapi.claims.entity.IncidentType;
import com.ceci.claimsworkbenchapi.claims.entity.InspectionAuthority;
import com.ceci.claimsworkbenchapi.claims.entity.InsuranceTier;
import com.ceci.claimsworkbenchapi.claims.entity.Market;
import com.ceci.claimsworkbenchapi.claims.entity.SettlementType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Schema(description = "Detailed claim view including claimant, policy, repair partner, status, and version")
public record ClaimDetailResponse(
        UUID id,
        UUID ownerUserId,

        String name,
        String email,
        String contactNumber,
        String addressLine1,
        String addressLine2,
        String city,
        String pinCode,

        String insuranceName,
        InsuranceTier insuranceType,
        Market market,
        String currency,

        ClaimingAsset claimingAsset,
        IncidentType incidentType,
        InspectionAuthority incidentInspectionAuthority,
        String incidentLocation,
        SettlementType settlementType,

        String directorName,
        String directorEmail,
        String claimAdjusterName,
        String claimAdjusterEmail,

        BigDecimal estimatedTotalRepairCosts,
        BigDecimal totalInsuredSum,

        String partnerRepairCompany,
        String repairContactName,
        String repairContactNumber,
        String repairContactEmail,
        String repairCompanyFullAddress,

        ClaimStatus status,
        String statusDisplayName,
        String denialReason,
        String rejectionComment,
        boolean editableByCurrentUser,
        Long version,
        Instant createdAt,
        Instant updatedAt
) {
}
