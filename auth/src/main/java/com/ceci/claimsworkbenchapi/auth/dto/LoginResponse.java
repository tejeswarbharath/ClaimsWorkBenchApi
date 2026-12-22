package com.ceci.claimsworkbenchapi.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "JWT authentication response")
public record LoginResponse(
        String accessToken,
        String tokenType,
        long expiresInSeconds,
        UserProfileDto user
) {
}
