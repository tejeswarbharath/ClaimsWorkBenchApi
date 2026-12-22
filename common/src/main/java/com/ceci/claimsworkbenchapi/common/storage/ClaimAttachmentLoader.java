package com.ceci.claimsworkbenchapi.common.storage;

/**
 * Port used across domain modules to retrieve raw attachment bytes for a stored document URI.
 */
public interface ClaimAttachmentLoader {

    byte[] loadBytes(String storageUri);
}
