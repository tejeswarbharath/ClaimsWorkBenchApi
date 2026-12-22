package com.ceci.claimsworkbenchapi.documents.service;

import com.ceci.claimsworkbenchapi.common.storage.ClaimAttachmentLoader;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Exposes resilient claim document loading to downstream notification email composition without
 * coupling the notifications module directly to storage adapters.
 */
@Component
@RequiredArgsConstructor
public class ResilientDocumentAttachmentLoader implements ClaimAttachmentLoader {

    private final ClaimDocumentService claimDocumentService;

    @Override
    public byte[] loadBytes(String storageUri) {
        return claimDocumentService.loadProtectedBytes(storageUri);
    }
}
