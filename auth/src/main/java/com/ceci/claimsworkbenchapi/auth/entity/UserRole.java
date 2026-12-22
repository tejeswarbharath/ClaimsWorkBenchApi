package com.ceci.claimsworkbenchapi.auth.entity;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum UserRole {
    ADMIN("Admin"),
    CONTRIBUTOR("Contributor");

    private final String displayName;
}
