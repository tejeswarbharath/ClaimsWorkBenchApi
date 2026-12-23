package com.ceci.claimsworkbenchapi.documents.service;

import com.ceci.claimsworkbenchapi.documents.config.DocumentStorageProperties;
import com.ceci.claimsworkbenchapi.documents.config.GcsCredentialsProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Provides OAuth2 Bearer access tokens for Google Cloud Storage:
 * prefers Service Account JSON self-signed JWT exchange (cached + auto-refreshed cleanly),
 * and falls back to static {@code DOCUMENT_GCS_ACCESS_TOKEN} when no Service Account JSON is provided.
 */
@Slf4j
final class GcsAccessTokenProvider {

    private static final String DEFAULT_TOKEN_URI = "https://oauth2.googleapis.com/token";
    private static final String GCS_SCOPE = "https://www.googleapis.com/auth/devstorage.read_write";
    private static final Duration EXPIRY_SAFETY_BUFFER = Duration.ofSeconds(120);
    private static final long ASSERTION_LIFETIME_SECONDS = 3600L;

    private final DocumentStorageProperties storageProperties;
    private final GcsCredentialsProperties credentialsProperties;
    private final RestClient tokenRestClient;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    private final Object lock = new Object();
    private ParsedServiceAccount parsedCredentials;
    private String cachedToken;
    private Instant cachedExpiresAt;

    GcsAccessTokenProvider(
            DocumentStorageProperties storageProperties,
            GcsCredentialsProperties credentialsProperties
    ) {
        this(
                storageProperties,
                credentialsProperties,
                createTokenRestClient(storageProperties),
                JsonMapper.builder().findAndAddModules().build(),
                Clock.systemUTC()
        );
    }

    GcsAccessTokenProvider(
            DocumentStorageProperties storageProperties,
            GcsCredentialsProperties credentialsProperties,
            RestClient tokenRestClient,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.storageProperties = Objects.requireNonNull(storageProperties);
        this.credentialsProperties = credentialsProperties == null
                ? GcsCredentialsProperties.empty()
                : credentialsProperties;
        this.tokenRestClient = Objects.requireNonNull(tokenRestClient);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.clock = Objects.requireNonNull(clock);
    }

    boolean supportsRefresh() {
        return credentialsProperties.hasServiceAccountCredentials();
    }

    String getAccessToken(boolean forceRefresh) {
        if (credentialsProperties.hasServiceAccountCredentials()) {
            return getOrRefreshServiceAccountToken(forceRefresh);
        }
        String staticToken = storageProperties.gcsAccessToken();
        if (staticToken == null || staticToken.isBlank()) {
            throw new IllegalStateException(
                    "app.documents.storage.credentials.json (or gcs-access-token) is required when storage mode is gcs"
            );
        }
        return staticToken;
    }

    private String getOrRefreshServiceAccountToken(boolean forceRefresh) {
        synchronized (lock) {
            Instant now = clock.instant();
            if (!forceRefresh
                    && cachedToken != null
                    && cachedExpiresAt != null
                    && now.plus(EXPIRY_SAFETY_BUFFER).isBefore(cachedExpiresAt)) {
                return cachedToken;
            }

            ParsedServiceAccount sa = ensureParsedServiceAccount();
            String signedJwt = buildSignedAssertion(sa, now);
            TokenResponse response = exchangeJwtForAccessToken(sa.tokenUri(), signedJwt);
            cachedToken = response.accessToken();
            cachedExpiresAt = now.plusSeconds(Math.max(180L, response.expiresInSeconds()));
            log.debug("Refreshed GCS OAuth2 access token for service account {}", sa.clientEmail());
            return cachedToken;
        }
    }

    private ParsedServiceAccount ensureParsedServiceAccount() {
        if (parsedCredentials != null) {
            return parsedCredentials;
        }
        String rawJson = credentialsProperties.resolveRawJson();
        if (rawJson.isBlank()) {
            throw new IllegalStateException("Configured GCS Service Account credentials are empty");
        }
        JsonNode json = objectMapper.readTree(rawJson);
        String clientEmail = json.path("client_email").asString("").trim();
        String privateKeyPem = json.path("private_key").asString("").trim();
        String privateKeyId = json.path("private_key_id").asString("").trim();
        String jsonTokenUri = json.path("token_uri").asString("").trim();

        if (clientEmail.isBlank() || privateKeyPem.isBlank()) {
            throw new IllegalStateException(
                    "GCS Service Account JSON must contain non-blank client_email and private_key"
            );
        }

        String tokenUri = !credentialsProperties.tokenUri().isBlank()
                ? credentialsProperties.tokenUri()
                : (!jsonTokenUri.isBlank() ? jsonTokenUri : DEFAULT_TOKEN_URI);

        PrivateKey privateKey = parsePkcs8PrivateKey(privateKeyPem);
        parsedCredentials = new ParsedServiceAccount(clientEmail, privateKeyId, privateKey, tokenUri);
        return parsedCredentials;
    }

    private String buildSignedAssertion(ParsedServiceAccount sa, Instant now) {
        long issuedAt = now.getEpochSecond();
        long expiresAt = issuedAt + ASSERTION_LIFETIME_SECONDS;

        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        header.put("typ", "JWT");
        if (!sa.privateKeyId().isBlank()) {
            header.put("kid", sa.privateKeyId());
        }

        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", sa.clientEmail());
        claims.put("scope", GCS_SCOPE);
        claims.put("aud", sa.tokenUri());
        claims.put("iat", issuedAt);
        claims.put("exp", expiresAt);

        String encodedHeader = base64Url(objectMapper.writeValueAsBytes(header));
        String encodedClaims = base64Url(objectMapper.writeValueAsBytes(claims));
        String signingInput = encodedHeader + "." + encodedClaims;
        byte[] signature = signSha256WithRsa(signingInput.getBytes(StandardCharsets.UTF_8), sa.privateKey());
        return signingInput + "." + base64Url(signature);
    }

    private TokenResponse exchangeJwtForAccessToken(String tokenUri, String assertionJwt) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer");
        form.add("assertion", assertionJwt);

        String responseBody = tokenRestClient.post()
                .uri(tokenUri)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(String.class);

        if (responseBody == null || responseBody.isBlank()) {
            throw new IllegalStateException("Google OAuth2 token endpoint returned an empty response");
        }
        JsonNode json = objectMapper.readTree(responseBody);
        String token = json.path("access_token").asString("").trim();
        if (token.isBlank()) {
            throw new IllegalStateException("Google OAuth2 token response did not include access_token");
        }
        long expiresIn = json.path("expires_in").asLong(ASSERTION_LIFETIME_SECONDS);
        return new TokenResponse(token, expiresIn);
    }

    private static PrivateKey parsePkcs8PrivateKey(String rawPem) {
        String normalized = rawPem
                .replace("\\n", "\n")
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s+", "");
        try {
            byte[] der = Base64.getDecoder().decode(normalized);
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            return keyFactory.generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (IllegalArgumentException | GeneralSecurityException ex) {
            throw new IllegalStateException("Invalid RSA private_key inside GCS Service Account JSON", ex);
        }
    }

    private static byte[] signSha256WithRsa(byte[] input, PrivateKey privateKey) {
        try {
            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(privateKey);
            signer.update(input);
            return signer.sign();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to sign GCS OAuth2 JWT assertion", ex);
        }
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static RestClient createTokenRestClient(DocumentStorageProperties storageProperties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(storageProperties.gcsConnectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(storageProperties.gcsReadTimeoutMs()));
        return RestClient.builder().requestFactory(requestFactory).build();
    }

    private record ParsedServiceAccount(
            String clientEmail,
            String privateKeyId,
            PrivateKey privateKey,
            String tokenUri
    ) {
    }

    private record TokenResponse(String accessToken, long expiresInSeconds) {
    }
}
