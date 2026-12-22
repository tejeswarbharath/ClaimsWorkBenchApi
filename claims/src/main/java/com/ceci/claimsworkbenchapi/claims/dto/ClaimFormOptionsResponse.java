package com.ceci.claimsworkbenchapi.claims.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "Reference metadata for ProtectYou Insurance claim intake and filters")
public record ClaimFormOptionsResponse(
        List<MarketOptionDto> markets,
        List<OptionItemDto> insuranceTiers,
        List<OptionItemDto> claimingAssets,
        List<OptionItemDto> incidentTypes,
        List<OptionItemDto> inspectionAuthorities,
        List<OptionItemDto> settlementTypes,
        List<OptionItemDto> claimStatuses
) {
}
