package com.ceci.claimsworkbenchapi.documents.dto;

public record ClaimDocumentDownload(
        ClaimDocumentDto metadata,
        byte[] content
) {
}
