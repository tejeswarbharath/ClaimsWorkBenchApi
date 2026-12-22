package com.ceci.claimsworkbenchapi.auth.dto;

import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

@Schema(description = "Authenticated user profile")
public record UserProfileDto(
        UUID id,
        String name,
        String email,
        UserRole role,
        String roleDisplayName,
        String avatarUrl
) {
}
