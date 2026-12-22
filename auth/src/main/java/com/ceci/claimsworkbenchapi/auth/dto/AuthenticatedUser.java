package com.ceci.claimsworkbenchapi.auth.dto;

import com.ceci.claimsworkbenchapi.auth.entity.UserRole;

import java.util.UUID;

public record AuthenticatedUser(
        UUID id,
        String name,
        String email,
        UserRole role,
        String avatarUrl
) {
}
