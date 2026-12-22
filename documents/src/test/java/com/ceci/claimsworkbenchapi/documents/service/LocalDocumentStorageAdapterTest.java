package com.ceci.claimsworkbenchapi.documents.service;

import com.ceci.claimsworkbenchapi.common.exception.BusinessValidationException;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import com.ceci.claimsworkbenchapi.documents.config.DocumentStorageProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalDocumentStorageAdapterTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldStoreAndLoadDocumentLocallyPreservingGcsMetadataFormat() {
        DocumentStorageProperties props = new DocumentStorageProperties(
                DocumentStorageProperties.StorageMode.LOCAL,
                tempDir.toString(),
                "protectyou-claims-documents",
                "claims",
                10_485_760L,
                null,
                null
        );
        LocalDocumentStorageAdapter adapter = new LocalDocumentStorageAdapter(props);

        UUID claimId = UUID.randomUUID();
        UUID objectId = UUID.randomUUID();
        byte[] payload = "PDF-sample-content".getBytes(StandardCharsets.UTF_8);

        StoredDocumentObject stored = adapter.store(
                claimId,
                objectId,
                "police-report.pdf",
                "application/pdf",
                payload
        );

        String expectedKey = "claims/" + claimId + "/" + objectId + "-police-report.pdf";
        assertThat(stored.storageUri()).isEqualTo("gs://protectyou-claims-documents/" + expectedKey);
        assertThat(stored.consoleUrl()).isEqualTo(
                "https://console.cloud.google.com/storage/browser/_details/protectyou-claims-documents/" + expectedKey
        );
        assertThat(Files.exists(tempDir.resolve(expectedKey))).isTrue();
        assertThat(adapter.load(stored.storageUri())).isEqualTo(payload);

        adapter.delete(stored.storageUri());
        assertThat(Files.exists(tempDir.resolve(expectedKey))).isFalse();
        adapter.delete(stored.storageUri());
    }

    @Test
    void shouldRejectUnsafeStorageUriAndMissingBinary() {
        DocumentStorageProperties props = new DocumentStorageProperties(
                DocumentStorageProperties.StorageMode.LOCAL,
                tempDir.toString(),
                "protectyou-claims-documents",
                "claims",
                10_485_760L,
                null,
                null
        );
        LocalDocumentStorageAdapter adapter = new LocalDocumentStorageAdapter(props);

        assertThatThrownBy(() -> adapter.load("https://example.com/file.pdf"))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> adapter.load("gs://protectyou-claims-documents/claims/../../secret.txt"))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> adapter.load("gs://protectyou-claims-documents/claims/missing.pdf"))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
