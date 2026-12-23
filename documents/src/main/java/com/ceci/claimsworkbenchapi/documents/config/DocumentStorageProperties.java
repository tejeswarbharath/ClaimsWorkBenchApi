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
        gcsBucket = normalizeBucket(gcsBucket);
        gcsPrefix = normalizePrefix(gcsPrefix);
        maxFileSizeBytes = maxFileSizeBytes <= 0 ? 10_485_760L : maxFileSizeBytes;
        gcsApiBaseUrl = (gcsApiBaseUrl == null || gcsApiBaseUrl.isBlank())
                ? "https://storage.googleapis.com"
                : gcsApiBaseUrl.trim().replaceAll("/+$", "");
        gcsAccessToken = normalizeAccessToken(gcsAccessToken);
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

    private static String normalizeBucket(String rawBucket) {
        if (rawBucket == null || rawBucket.isBlank()) {
            return "protectyou-claims-documents";
        }
        String candidate = rawBucket.trim();
        for (String prefix : new String[]{
                "gs://",
                "https://console.cloud.google.com/storage/browser/_details/",
                "https://console.cloud.google.com/storage/browser/",
                "https://storage.googleapis.com/"
        }) {
            if (candidate.regionMatches(true, 0, prefix, 0, prefix.length())) {
                candidate = candidate.substring(prefix.length());
                break;
            }
        }
        int slashIdx = candidate.indexOf('/');
        if (slashIdx >= 0) {
            candidate = candidate.substring(0, slashIdx);
        }
        candidate = candidate.trim();
        return candidate.isEmpty() ? "protectyou-claims-documents" : candidate;
    }

    private static String normalizeAccessToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return "";
        }
        String cleaned = rawToken.trim();
        if ((cleaned.startsWith("\"") && cleaned.endsWith("\""))
                || (cleaned.startsWith("'") && cleaned.endsWith("'"))) {
            cleaned = cleaned.substring(1, cleaned.length() - 1).trim();
        }
        cleaned = cleaned.replaceFirst("(?i)^bearer\\s+", "");
        return cleaned.replaceAll("\\s+", "");
    }

    private static String normalizePrefix(String rawPrefix) {
        if (rawPrefix == null || rawPrefix.isBlank()) {
            return "claims";
        }
        return rawPrefix.trim().replaceAll("^/+|/+$", "");
    }
}
