package com.ceci.claimsworkbenchapi.documents.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

@Schema(description = "Uploaded claim document metadata")
public record ClaimDocumentDto(
        UUID id,
        UUID claimId,
        String fileName,
        String contentType,
        Long sizeBytes,
        String storageUri,
        String consoleUrl,
        UUID uploadedByUserId,
        String uploadedByName,
        Instant uploadedAt
) {
}
