package com.ceci.claimsworkbenchapi.claims.dto;

import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimingAsset;
import com.ceci.claimsworkbenchapi.claims.entity.IncidentType;
import com.ceci.claimsworkbenchapi.claims.entity.InsuranceTier;
import com.ceci.claimsworkbenchapi.claims.entity.Market;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Schema(description = "Dashboard table row summary for a claim")
public record ClaimSummaryItemDto(
        UUID id,
        String claimantName,
        String claimantEmail,
        String insuranceName,
        InsuranceTier insuranceType,
        Market market,
        String currency,
        ClaimingAsset claimingAsset,
        IncidentType incidentType,
        String claimAdjusterName,
        String claimAdjusterEmail,
        BigDecimal estimatedTotalRepairCosts,
        BigDecimal totalInsuredSum,
        ClaimStatus status,
        String statusDisplayName,
        Long version,
        Instant createdAt,
        Instant updatedAt
) {
}
