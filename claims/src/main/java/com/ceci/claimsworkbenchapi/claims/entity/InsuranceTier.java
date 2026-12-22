package com.ceci.claimsworkbenchapi.claims.entity;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum InsuranceTier {
    GOLD_TIER("Gold Tier"),
    PLATINUM_TIER("Platinum Tier"),
    TITANIUM_TIER("Titanium Tier");

    private final String displayName;
}
