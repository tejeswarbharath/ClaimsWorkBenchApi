package com.ceci.claimsworkbenchapi.documents.service;

import com.ceci.claimsworkbenchapi.common.exception.BusinessValidationException;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import com.ceci.claimsworkbenchapi.documents.config.DocumentStorageProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

@Slf4j
@Component
@ConditionalOnProperty(name = "app.documents.storage.mode", havingValue = "local", matchIfMissing = true)
public class LocalDocumentStorageAdapter implements DocumentStoragePort {

    private final DocumentStorageProperties properties;
    private final Path rootDirectory;

    public LocalDocumentStorageAdapter(DocumentStorageProperties properties) {
        this.properties = properties;
        this.rootDirectory = Path.of(properties.localRootDir()).toAbsolutePath().normalize();
    }

    @Override
    public StoredDocumentObject store(
            UUID claimId,
            UUID objectId,
            String sanitizedFileName,
            String contentType,
            byte[] content
    ) {
        String objectKey = StoragePathSupport.buildObjectKey(
                properties.gcsPrefix(),
                claimId,
                objectId,
                sanitizedFileName
        );
        Path targetPath = resolveSafePath(objectKey);
        try {
            Files.createDirectories(targetPath.getParent());
            Files.write(targetPath, content);
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to store document locally at " + targetPath, ex);
        }

        StoredDocumentObject stored = StoragePathSupport.toStoredObject(properties.gcsBucket(), objectKey);
        log.debug("Stored claim document locally at {} (URI={})", targetPath, stored.storageUri());
        return stored;
    }

    @Override
    public byte[] load(String storageUri) {
        StoragePathSupport.GcsLocation location = StoragePathSupport.parseStorageUri(storageUri);
        Path sourcePath = resolveSafePath(location.objectKey());
        if (!Files.exists(sourcePath) || !Files.isRegularFile(sourcePath)) {
            throw new ResourceNotFoundException("Stored document binary not found");
        }
        try {
            return Files.readAllBytes(sourcePath);
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to read stored document from " + sourcePath, ex);
        }
    }

    @Override
    public void delete(String storageUri) {
        StoragePathSupport.GcsLocation location = StoragePathSupport.parseStorageUri(storageUri);
        Path targetPath = resolveSafePath(location.objectKey());
        try {
            Files.deleteIfExists(targetPath);
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to delete stored document at " + targetPath, ex);
        }
    }

    private Path resolveSafePath(String objectKey) {
        Path resolved = rootDirectory.resolve(objectKey).normalize();
        if (!resolved.startsWith(rootDirectory)) {
            throw new BusinessValidationException("Invalid document storage path");
        }
        return resolved;
    }
}
