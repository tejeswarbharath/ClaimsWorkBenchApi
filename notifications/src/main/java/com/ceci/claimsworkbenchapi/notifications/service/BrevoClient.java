package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.config.BrevoProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Dispatches transactional emails and Base64-encoded attachments through Brevo's HTTP v3 API (HTTPS port 443).
 */
@Slf4j
@Component
public class BrevoClient {

    /**
     * File extensions officially permitted by Brevo's POST /v3/smtp/email attachment schema.
     */
    private static final Set<String> SUPPORTED_ATTACHMENT_EXTENSIONS = Set.of(
            "pdf", "doc", "docx", "docm", "xls", "xlsx", "ods", "csv", "txt", "rtf",
            "ppt", "pptx", "ics", "xml",
            "jpg", "jpeg", "png", "gif", "bmp", "tif", "tiff",
            "zip", "tar"
    );

    private final BrevoProperties properties;
    private final RestClient restClient;

    @Autowired
    public BrevoClient(BrevoProperties properties) {
        this(properties, createRestClient(properties));
    }

    BrevoClient(BrevoProperties properties, RestClient restClient) {
        this.properties = Objects.requireNonNull(properties, "BrevoProperties must not be null");
        this.restClient = Objects.requireNonNull(restClient, "RestClient must not be null");
    }

    static RestClient createRestClient(BrevoProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.connectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(properties.readTimeoutMs()));

        return RestClient.builder()
                .baseUrl(properties.apiBaseUrl())
                .requestFactory(requestFactory)
                .build();
    }

    public void sendEmail(BrevoEmailRequest request) {
        Objects.requireNonNull(request, "BrevoEmailRequest must not be null");
        if (!properties.hasApiKey()) {
            throw new IllegalStateException(
                    "BREVO_API_KEY is required when app.notifications.mail.provider=brevo"
            );
        }

        String recipientTo = request.to() == null ? "" : request.to().trim();
        if (recipientTo.isBlank()) {
            throw new IllegalStateException("Brevo recipient 'to' email address is required");
        }

        String senderEmail = resolveSenderEmail(request.senderEmail());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sender", Map.of(
                "name", properties.senderName(),
                "email", senderEmail
        ));
        body.put("to", List.of(Map.of("email", recipientTo)));

        List<Map<String, String>> ccList = sanitizeCcList(recipientTo, request.cc());
        if (!ccList.isEmpty()) {
            body.put("cc", ccList);
        }
        if (request.replyTo() != null && !request.replyTo().isBlank()) {
            body.put("replyTo", Map.of("email", request.replyTo().trim()));
        }
        body.put("subject", request.subject());
        body.put("textContent", request.textContent());

        List<Map<String, String>> attachments = buildSupportedAttachments(request.attachments());
        if (!attachments.isEmpty()) {
            body.put("attachment", attachments);
        }

        restClient.post()
                .uri("/v3/smtp/email")
                .header("api-key", properties.apiKey())
                .accept(MediaType.APPLICATION_JSON)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .toBodilessEntity();
    }

    private List<Map<String, String>> sanitizeCcList(String toEmail, List<String> rawCc) {
        if (rawCc == null || rawCc.isEmpty()) {
            return List.of();
        }
        String normalizedTo = toEmail.toLowerCase(Locale.ROOT);
        Set<String> seen = new LinkedHashSet<>();
        seen.add(normalizedTo);

        return rawCc.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(email -> !email.isBlank())
                .filter(email -> seen.add(email.toLowerCase(Locale.ROOT)))
                .map(email -> Map.of("email", email))
                .toList();
    }

    private List<Map<String, String>> buildSupportedAttachments(List<BrevoAttachment> rawAttachments) {
        if (rawAttachments == null || rawAttachments.isEmpty()) {
            return List.of();
        }
        return rawAttachments.stream()
                .filter(att -> att != null && att.bytes() != null && att.bytes().length > 0)
                .filter(att -> {
                    boolean supported = isSupportedExtension(att.fileName());
                    if (!supported) {
                        log.warn(
                                "Skipping Brevo attachment '{}' because its extension is not in Brevo's API whitelist (storage link remains in email body)",
                                att.fileName()
                        );
                    }
                    return supported;
                })
                .map(att -> Map.of(
                        "name", att.fileName(),
                        "content", Base64.getEncoder().encodeToString(att.bytes())
                ))
                .toList();
    }

    static boolean isSupportedExtension(String fileName) {
        if (fileName == null) {
            return false;
        }
        int dotIdx = fileName.lastIndexOf('.');
        if (dotIdx <= 0 || dotIdx == fileName.length() - 1) {
            return false;
        }
        String ext = fileName.substring(dotIdx + 1).toLowerCase(Locale.ROOT);
        return SUPPORTED_ATTACHMENT_EXTENSIONS.contains(ext);
    }

    public String resolveSenderEmail(String fallbackSenderEmail) {
        if (properties.senderEmail() != null && !properties.senderEmail().isBlank()) {
            return properties.senderEmail().trim();
        }
        if (fallbackSenderEmail != null && !fallbackSenderEmail.isBlank()) {
            return fallbackSenderEmail.trim();
        }
        throw new IllegalStateException(
                "A verified Brevo sender email is required (set BREVO_SENDER_EMAIL or NOTIFICATIONS_MAIL_FROM)"
        );
    }

    public record BrevoAttachment(String fileName, byte[] bytes) {
    }

    public record BrevoEmailRequest(
            String senderEmail,
            String to,
            List<String> cc,
            String replyTo,
            String subject,
            String textContent,
            List<BrevoAttachment> attachments
    ) {
    }
}
