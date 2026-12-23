package com.ceci.claimsworkbenchapi.notifications.config;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * HTTP API settings for sending transactional emails via Brevo ({@code https://api.brevo.com/v3/smtp/email})
 * over port 443 (works cleanly on Render Free tier without outbound SMTP port access).
 */
@Validated
@ConfigurationProperties(prefix = "app.notifications.brevo")
public record BrevoProperties(
        String apiKey,
        String senderEmail,
        String senderName,
        String apiBaseUrl,
        @Min(100) long connectTimeoutMs,
        @Min(100) long readTimeoutMs
) {

    public BrevoProperties {
        apiKey = cleanSecret(apiKey);
        senderEmail = unquote(senderEmail);
        senderName = (senderName == null || senderName.isBlank())
                ? "ProtectYou Claims Workbench"
                : senderName.trim();
        apiBaseUrl = (apiBaseUrl == null || apiBaseUrl.isBlank())
                ? "https://api.brevo.com"
                : apiBaseUrl.trim().replaceAll("/+$", "");
        connectTimeoutMs = connectTimeoutMs <= 0 ? 5_000L : connectTimeoutMs;
        readTimeoutMs = readTimeoutMs <= 0 ? 10_000L : readTimeoutMs;
    }

    public boolean hasApiKey() {
        return !apiKey.isBlank();
    }

    private static String unquote(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String trimmed = raw.trim();
        if ((trimmed.startsWith("\"") && trimmed.endsWith("\""))
                || (trimmed.startsWith("'") && trimmed.endsWith("'"))) {
            return trimmed.substring(1, trimmed.length() - 1).trim();
        }
        return trimmed;
    }

    private static String cleanSecret(String raw) {
        return unquote(raw).replaceAll("\\s+", "");
    }
}
