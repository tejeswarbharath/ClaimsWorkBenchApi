package com.ceci.claimsworkbenchapi.claims.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;

@Schema(description = "Dashboard summary cards payload scoped to the current user")
public record DashboardSummaryResponse(
        long totalClaims,
        long openClaimsCount,
        long deniedClaimsCount,
        long completedClaimsCount,
        BigDecimal openEstimatedRepairCosts,
        BigDecimal openTotalInsuredSum,
        List<MarketExposureDto> marketExposures
) {
}
