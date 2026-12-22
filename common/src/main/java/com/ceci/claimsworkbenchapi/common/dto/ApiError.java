package com.ceci.claimsworkbenchapi.common.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.List;

@Schema(description = "Consistent API error response payload")
public record ApiError(
        @Schema(description = "UTC timestamp when the error occurred", example = "2026-12-22T06:00:00Z")
        Instant timestamp,
        @Schema(description = "HTTP status code", example = "400")
        int status,
        @Schema(description = "HTTP status reason phrase", example = "Bad Request")
        String error,
        @Schema(description = "Application-specific machine-readable error code", example = "VALIDATION_ERROR")
        String code,
        @Schema(description = "Human-readable error summary", example = "Validation failed for one or more fields")
        String message,
        @Schema(description = "Request path that produced the error", example = "/api/claims")
        String path,
        @Schema(description = "Optional list of field-level validation errors")
        List<FieldErrorDetail> fieldErrors
) {

    public static ApiError of(HttpStatus status, String code, String message, String path) {
        return new ApiError(
                Instant.now(),
                status.value(),
                status.getReasonPhrase(),
                code,
                message,
                path,
                List.of()
        );
    }

    public static ApiError validation(
            HttpStatus status,
            String code,
            String message,
            String path,
            List<FieldErrorDetail> fieldErrors
    ) {
        return new ApiError(
                Instant.now(),
                status.value(),
                status.getReasonPhrase(),
                code,
                message,
                path,
                fieldErrors == null ? List.of() : List.copyOf(fieldErrors)
        );
    }
}
