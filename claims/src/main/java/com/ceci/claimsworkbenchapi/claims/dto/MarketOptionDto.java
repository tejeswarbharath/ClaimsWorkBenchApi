package com.ceci.claimsworkbenchapi.claims.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Insurance market and billing currency option")
public record MarketOptionDto(
        @Schema(description = "ISO-style market code", example = "US")
        String code,
        @Schema(description = "Market name", example = "United States")
        String name,
        @Schema(description = "Geographic region", example = "North America")
        String region,
        @Schema(description = "ISO 4217 currency code", example = "USD")
        String currencyCode
) {
}
