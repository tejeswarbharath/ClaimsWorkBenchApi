package com.ceci.claimsworkbenchapi.common.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Field-level validation error detail")
public record FieldErrorDetail(
        @Schema(description = "Field or parameter name", example = "estimatedTotalRepairCosts")
        String field,
        @Schema(description = "Validation error message", example = "must be greater than or equal to 0")
        String message
) {
}
