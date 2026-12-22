package com.ceci.claimsworkbenchapi.documents.service;

import java.util.UUID;

public interface DocumentStoragePort {

    StoredDocumentObject store(
            UUID claimId,
            UUID objectId,
            String sanitizedFileName,
            String contentType,
            byte[] content
    );

    byte[] load(String storageUri);

    void delete(String storageUri);
}
