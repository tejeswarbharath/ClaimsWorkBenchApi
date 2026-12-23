package com.ceci.claimsworkbenchapi.notifications.config;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.Locale;

/**
 * OAuth2 + HTTP settings for dispatching outbound claim notifications over the Google Gmail REST API (port 443).
 */
@Validated
@ConfigurationProperties(prefix = "app.notifications.gmail-api")
public record GmailApiProperties(
        String clientId,
        String clientSecret,
        String refreshToken,
        String tokenUri,
        String apiBaseUrl,
        @Min(100) long connectTimeoutMs,
        @Min(100) long readTimeoutMs
) {

    public enum MailProvider {
        SMTP,
        GMAIL_API;

        public static MailProvider fromProperty(String rawValue) {
            if (rawValue == null || rawValue.isBlank()) {
                return SMTP;
            }
            String normalized = rawValue.trim().toLowerCase(Locale.ROOT);
            return switch (normalized) {
                case "smtp" -> SMTP;
                case "gmail-api", "gmail_api", "gmailapi" -> GMAIL_API;
                default -> throw new IllegalArgumentException(
                        "Unsupported app.notifications.mail.provider value: " + rawValue + " (expected smtp or gmail-api)"
                );
            };
        }
    }

    public GmailApiProperties {
        clientId = cleanSecret(clientId);
        clientSecret = cleanSecret(clientSecret);
        refreshToken = cleanSecret(refreshToken);
        tokenUri = (tokenUri == null || tokenUri.isBlank())
                ? "https://oauth2.googleapis.com/token"
                : tokenUri.trim();
        apiBaseUrl = (apiBaseUrl == null || apiBaseUrl.isBlank())
                ? "https://gmail.googleapis.com"
                : apiBaseUrl.trim().replaceAll("/+$", "");
        connectTimeoutMs = connectTimeoutMs <= 0 ? 5_000L : connectTimeoutMs;
        readTimeoutMs = readTimeoutMs <= 0 ? 10_000L : readTimeoutMs;
    }

    public boolean hasCredentials() {
        return !clientId.isBlank() && !clientSecret.isBlank() && !refreshToken.isBlank();
    }

    private static String cleanSecret(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return raw.trim().replaceAll("\\s+", "");
    }
}
