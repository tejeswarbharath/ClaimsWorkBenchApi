package com.ceci.claimsworkbenchapi.claims.dto;

import com.ceci.claimsworkbenchapi.claims.entity.Market;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

@Schema(description = "Outstanding open claim liability exposure grouped by market and currency")
public record MarketExposureDto(
        Market market,
        String marketName,
        String currency,
        long openClaimCount,
        BigDecimal estimatedRepairCosts,
        BigDecimal totalInsuredSum
) {
}
