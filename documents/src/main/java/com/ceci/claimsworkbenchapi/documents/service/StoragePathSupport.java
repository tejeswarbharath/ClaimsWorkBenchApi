package com.ceci.claimsworkbenchapi.documents.service;

import com.ceci.claimsworkbenchapi.common.exception.BusinessValidationException;

import java.util.UUID;

final class StoragePathSupport {

    private static final String GS_SCHEME = "gs://";
    private static final String CONSOLE_PREFIX = "https://console.cloud.google.com/storage/browser/_details/";

    private StoragePathSupport() {
    }

    static String buildObjectKey(String prefix, UUID claimId, UUID objectId, String sanitizedFileName) {
        String keySuffix = claimId + "/" + objectId + "-" + sanitizedFileName;
        return (prefix == null || prefix.isBlank()) ? keySuffix : prefix + "/" + keySuffix;
    }

    static StoredDocumentObject toStoredObject(String bucket, String objectKey) {
        return new StoredDocumentObject(
                GS_SCHEME + bucket + "/" + objectKey,
                CONSOLE_PREFIX + bucket + "/" + objectKey
        );
    }

    static GcsLocation parseStorageUri(String storageUri) {
        if (storageUri == null || !storageUri.startsWith(GS_SCHEME)) {
            throw new BusinessValidationException("Invalid storage URI format");
        }
        String remainder = storageUri.substring(GS_SCHEME.length());
        int slashIndex = remainder.indexOf('/');
        if (slashIndex <= 0 || slashIndex == remainder.length() - 1) {
            throw new BusinessValidationException("Invalid storage URI format");
        }
        String bucket = remainder.substring(0, slashIndex);
        String objectKey = remainder.substring(slashIndex + 1);
        if (objectKey.contains("..") || objectKey.contains("\\")) {
            throw new BusinessValidationException("Unsafe document object key");
        }
        return new GcsLocation(bucket, objectKey);
    }

    record GcsLocation(String bucket, String objectKey) {
    }
}
