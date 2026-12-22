package com.ceci.claimsworkbenchapi.claims.entity;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum InspectionAuthority {
    POLICE("Police"),
    FIRE_SAFETY("Fire Safety"),
    LICENSED_MOTOR_SURVEYOR("Licensed Motor Surveyor"),
    OTHER_OFFICIALS("Other Officials");

    private final String displayName;
}
