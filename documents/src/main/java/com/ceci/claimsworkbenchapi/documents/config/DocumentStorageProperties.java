package com.ceci.claimsworkbenchapi.documents.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.documents.storage")
public record DocumentStorageProperties(
        StorageMode mode,
        @NotBlank String localRootDir,
        @NotBlank String gcsBucket,
        String gcsPrefix,
        @Min(1) long maxFileSizeBytes,
        String gcsApiBaseUrl,
        String gcsAccessToken,
        @Min(100) long gcsConnectTimeoutMs,
        @Min(100) long gcsReadTimeoutMs
) {

    public enum StorageMode {
        LOCAL,
        GCS
    }

    public DocumentStorageProperties {
        mode = mode == null ? StorageMode.LOCAL : mode;
        localRootDir = (localRootDir == null || localRootDir.isBlank())
                ? "./data/claim-documents"
                : localRootDir.trim();
        gcsBucket = (gcsBucket == null || gcsBucket.isBlank())
                ? "protectyou-claims-documents"
                : gcsBucket.trim();
        gcsPrefix = normalizePrefix(gcsPrefix);
        maxFileSizeBytes = maxFileSizeBytes <= 0 ? 10_485_760L : maxFileSizeBytes;
        gcsApiBaseUrl = (gcsApiBaseUrl == null || gcsApiBaseUrl.isBlank())
                ? "https://storage.googleapis.com"
                : gcsApiBaseUrl.trim().replaceAll("/+$", "");
        gcsAccessToken = gcsAccessToken == null ? "" : gcsAccessToken.trim();
        gcsConnectTimeoutMs = gcsConnectTimeoutMs <= 0 ? 3_000L : gcsConnectTimeoutMs;
        gcsReadTimeoutMs = gcsReadTimeoutMs <= 0 ? 15_000L : gcsReadTimeoutMs;
    }

    public static DocumentStorageProperties localDefaults(String localRootDir, long maxFileSizeBytes) {
        return new DocumentStorageProperties(
                StorageMode.LOCAL,
                localRootDir,
                "protectyou-claims-documents",
                "claims",
                maxFileSizeBytes,
                null,
                null,
                3_000L,
                15_000L
        );
    }

    private static String normalizePrefix(String rawPrefix) {
        if (rawPrefix == null || rawPrefix.isBlank()) {
            return "claims";
        }
        return rawPrefix.trim().replaceAll("^/+|/+$", "");
    }
}
