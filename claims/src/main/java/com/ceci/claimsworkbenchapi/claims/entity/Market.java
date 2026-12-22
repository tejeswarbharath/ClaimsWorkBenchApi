package com.ceci.claimsworkbenchapi.claims.entity;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum Market {
    US("United States", "North America", "USD"),
    UK("United Kingdom", "Europe", "GBP"),
    EU("European Union", "Europe", "EUR"),
    IN("India", "Asia Pacific", "INR"),
    SG("Singapore", "Asia Pacific", "SGD"),
    AU("Australia", "Asia Pacific", "AUD");

    private final String displayName;
    private final String region;
    private final String currencyCode;
}
