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
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Dispatches transactional emails and Base64-encoded attachments through Brevo's HTTP v3 API (HTTPS port 443).
 */
@Slf4j
@Component
public class BrevoClient {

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

        String senderEmail = resolveSenderEmail(request.senderEmail());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sender", Map.of(
                "name", properties.senderName(),
                "email", senderEmail
        ));
        body.put("to", List.of(Map.of("email", request.to())));
        if (request.cc() != null && !request.cc().isEmpty()) {
            body.put("cc", request.cc().stream()
                    .filter(email -> email != null && !email.isBlank())
                    .map(email -> Map.of("email", email.trim()))
                    .toList());
        }
        if (request.replyTo() != null && !request.replyTo().isBlank()) {
            body.put("replyTo", Map.of("email", request.replyTo().trim()));
        }
        body.put("subject", request.subject());
        body.put("textContent", request.textContent());

        if (request.attachments() != null && !request.attachments().isEmpty()) {
            body.put("attachment", request.attachments().stream()
                    .map(att -> Map.of(
                            "name", att.fileName(),
                            "content", Base64.getEncoder().encodeToString(att.bytes())
                    ))
                    .toList());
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
