package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.config.GmailApiProperties;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.mail.MailPreparationException;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;

/**
 * Dispatches RFC 2822 {@link MimeMessage} payloads via Google's Gmail REST API over HTTPS (port 443),
 * refreshing short-lived OAuth2 access tokens transparently from a long-lived refresh token.
 */
@Slf4j
@Component
public class GmailApiClient {

    private static final Duration EXPIRY_SAFETY_BUFFER = Duration.ofSeconds(60);
    private static final long DEFAULT_EXPIRES_IN_SECONDS = 3600L;

    private final GmailApiProperties properties;
    private final RestClient apiRestClient;
    private final RestClient tokenRestClient;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    private final Object tokenLock = new Object();
    private String cachedAccessToken;
    private Instant cachedExpiresAt;

    @Autowired
    public GmailApiClient(
            GmailApiProperties properties,
            ObjectProvider<ObjectMapper> objectMapperProvider
    ) {
        this(
                properties,
                createRestClient(properties.apiBaseUrl(), properties),
                createRestClient("", properties),
                objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().findAndAddModules().build()),
                Clock.systemUTC()
        );
    }

    GmailApiClient(
            GmailApiProperties properties,
            RestClient apiRestClient,
            RestClient tokenRestClient,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.properties = Objects.requireNonNull(properties, "GmailApiProperties must not be null");
        this.apiRestClient = Objects.requireNonNull(apiRestClient, "apiRestClient must not be null");
        this.tokenRestClient = Objects.requireNonNull(tokenRestClient, "tokenRestClient must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "ObjectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "Clock must not be null");
    }

    static RestClient createRestClient(String baseUrl, GmailApiProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.connectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(properties.readTimeoutMs()));

        RestClient.Builder builder = RestClient.builder().requestFactory(requestFactory);
        if (baseUrl != null && !baseUrl.isBlank()) {
            builder.baseUrl(baseUrl);
        }
        return builder.build();
    }

    public void sendMimeMessage(MimeMessage mimeMessage) {
        Objects.requireNonNull(mimeMessage, "MimeMessage must not be null");
        requireCredentials();

        String rawEncoded = encodeMimeMessage(mimeMessage);
        String accessToken = getValidAccessToken(false);

        try {
            postSendRequest(accessToken, rawEncoded);
        } catch (HttpClientErrorException.Unauthorized unauthorizedEx) {
            log.warn("Gmail API rejected cached access token (401); refreshing OAuth2 token and retrying once");
            String freshToken = getValidAccessToken(true);
            postSendRequest(freshToken, rawEncoded);
        }
    }

    private void postSendRequest(String accessToken, String rawEncoded) {
        apiRestClient.post()
                .uri("/gmail/v1/users/me/messages/send")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("raw", rawEncoded))
                .retrieve()
                .toBodilessEntity();
    }

    private String getValidAccessToken(boolean forceRefresh) {
        synchronized (tokenLock) {
            Instant now = clock.instant();
            if (!forceRefresh
                    && cachedAccessToken != null
                    && cachedExpiresAt != null
                    && now.plus(EXPIRY_SAFETY_BUFFER).isBefore(cachedExpiresAt)) {
                return cachedAccessToken;
            }

            TokenResponse refreshed = fetchAccessToken();
            cachedAccessToken = refreshed.accessToken();
            cachedExpiresAt = now.plusSeconds(Math.max(120L, refreshed.expiresInSeconds()));
            return cachedAccessToken;
        }
    }

    private TokenResponse fetchAccessToken() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", properties.clientId());
        form.add("client_secret", properties.clientSecret());
        form.add("refresh_token", properties.refreshToken());
        form.add("grant_type", "refresh_token");

        String responseBody = tokenRestClient.post()
                .uri(properties.tokenUri())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(String.class);

        if (responseBody == null || responseBody.isBlank()) {
            throw new IllegalStateException("Google OAuth2 token endpoint returned an empty response");
        }

        JsonNode json = objectMapper.readTree(responseBody);
        String token = json.path("access_token").asText("");
        if (token.isBlank()) {
            throw new IllegalStateException("Google OAuth2 token response did not include access_token");
        }
        long expiresIn = json.path("expires_in").asLong(DEFAULT_EXPIRES_IN_SECONDS);
        return new TokenResponse(token, expiresIn);
    }

    private String encodeMimeMessage(MimeMessage mimeMessage) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            mimeMessage.writeTo(out);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray());
        } catch (IOException | MessagingException ex) {
            throw new MailPreparationException("Failed to serialize MIME message for Gmail API", ex);
        }
    }

    private void requireCredentials() {
        if (!properties.hasCredentials()) {
            throw new IllegalStateException(
                    "GMAIL_API_CLIENT_ID, GMAIL_API_CLIENT_SECRET, and GMAIL_API_REFRESH_TOKEN are required when app.notifications.mail.provider=gmail-api"
            );
        }
    }

    private record TokenResponse(String accessToken, long expiresInSeconds) {
    }
}
