package com.ceci.claimsworkbenchapi.documents.mapper;

import com.ceci.claimsworkbenchapi.documents.dto.ClaimDocumentDto;
import com.ceci.claimsworkbenchapi.documents.entity.ClaimDocument;
import org.springframework.stereotype.Component;

@Component
public class ClaimDocumentMapper {

    public ClaimDocumentDto toDto(ClaimDocument document) {
        return new ClaimDocumentDto(
                document.getId(),
                document.getClaim().getId(),
                document.getFileName(),
                document.getContentType(),
                document.getSizeBytes(),
                document.getStorageUri(),
                document.getConsoleUrl(),
                document.getUploadedByUser().getId(),
                document.getUploadedByUser().getName(),
                document.getUploadedAt()
        );
    }
}
