package com.ceci.claimsworkbenchapi.claims.entity;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum ClaimingAsset {
    CARS("Cars"),
    BIKES("Bikes"),
    COMMERCIAL_VEHICLES("Commercial Vehicles"),
    HOMES("Homes"),
    OFFICES("Offices"),
    FACTORIES("Factories");

    private final String displayName;
}
