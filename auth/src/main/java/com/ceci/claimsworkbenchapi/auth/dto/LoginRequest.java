package com.ceci.claimsworkbenchapi.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

@Schema(description = "User login credentials")
public record LoginRequest(
        @NotBlank(message = "Email is required")
        @Email(message = "Valid email is required")
        @Schema(example = "admin@protectyou.insure")
        String email,

        @NotBlank(message = "Password is required")
        @Schema(example = "Admin@123")
        String password
) {
}
