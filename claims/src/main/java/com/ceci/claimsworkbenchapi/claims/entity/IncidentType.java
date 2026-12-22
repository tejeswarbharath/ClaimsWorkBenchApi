package com.ceci.claimsworkbenchapi.claims.entity;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum IncidentType {
    ROAD_ACCIDENT("Road Accident"),
    VEHICLE_THEFT("Vehicle Theft"),
    FLOOD_DAMAGE("Flood Damage"),
    FIRE("Fire"),
    NATURAL_DISASTER("Natural Disaster"),
    BURGLARY("Burglary"),
    BURST_PIPES("Burst Pipes");

    private final String displayName;
}
