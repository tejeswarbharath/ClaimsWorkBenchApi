package com.ceci.claimsworkbenchapi.documents.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

/**
 * Optional Google Cloud Service Account JSON credentials for automatic OAuth2 Bearer token minting and rotation
 * (eliminating manual 60-minute {@code DOCUMENT_GCS_ACCESS_TOKEN} refreshes).
 */
@ConfigurationProperties(prefix = "app.documents.storage.credentials")
public record GcsCredentialsProperties(
        String json,
        String file,
        String tokenUri
) {

    public GcsCredentialsProperties {
        json = json == null ? "" : json.trim();
        file = file == null ? "" : file.trim();
        tokenUri = tokenUri == null ? "" : tokenUri.trim();
    }

    public static GcsCredentialsProperties empty() {
        return new GcsCredentialsProperties("", "", "");
    }

    public boolean hasServiceAccountCredentials() {
        return !json.isBlank() || !file.isBlank();
    }

    /**
     * Resolves Service Account JSON text from raw JSON, Base64-encoded JSON, or a readable file path.
     */
    public String resolveRawJson() {
        if (!json.isBlank()) {
            return decodeIfBase64(unquote(json));
        }
        if (!file.isBlank()) {
            try {
                return Files.readString(Path.of(file), StandardCharsets.UTF_8).trim();
            } catch (IOException ex) {
                throw new UncheckedIOException("Failed to read GCS credentials file: " + file, ex);
            }
        }
        return "";
    }

    private static String decodeIfBase64(String candidate) {
        if (candidate.startsWith("{")) {
            return candidate;
        }
        String compact = candidate.replaceAll("\\s+", "");
        if (compact.startsWith("{")) {
            return compact;
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(compact);
            String decodedText = new String(decoded, StandardCharsets.UTF_8).trim();
            if (decodedText.startsWith("{")) {
                return decodedText;
            }
        } catch (IllegalArgumentException ignored) {
            // Fall through and let JSON parser diagnose malformed input cleanly.
        }
        return candidate;
    }

    private static String unquote(String value) {
        if ((value.startsWith("\"") && value.endsWith("\""))
                || (value.startsWith("'") && value.endsWith("'"))) {
            return value.substring(1, value.length() - 1).trim();
        }
        return value;
    }
}
