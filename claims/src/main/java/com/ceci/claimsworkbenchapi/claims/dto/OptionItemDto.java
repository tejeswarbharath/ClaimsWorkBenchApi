package com.ceci.claimsworkbenchapi.claims.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Dropdown option entry")
public record OptionItemDto(
        @Schema(description = "Enum constant code", example = "GOLD_TIER")
        String code,
        @Schema(description = "Human-readable display label", example = "Gold Tier")
        String displayName
) {
}
