package com.ceci.claimsworkbenchapi.notifications.config;

import java.util.Locale;

/**
 * Supported outbound email dispatch transports.
 */
public enum MailProvider {
    SMTP,
    GMAIL_API,
    BREVO;

    public static MailProvider fromProperty(String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return SMTP;
        }
        String normalized = rawValue.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "smtp" -> SMTP;
            case "gmail-api", "gmail_api", "gmailapi" -> GMAIL_API;
            case "brevo", "brevo-api", "brevo_api" -> BREVO;
            default -> throw new IllegalArgumentException(
                    "Unsupported app.notifications.mail.provider value: " + rawValue
                            + " (expected smtp, brevo, or gmail-api)"
            );
        };
    }
}
