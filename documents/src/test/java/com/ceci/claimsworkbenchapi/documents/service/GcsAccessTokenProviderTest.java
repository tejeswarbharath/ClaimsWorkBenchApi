package com.ceci.claimsworkbenchapi.documents.service;

import com.ceci.claimsworkbenchapi.documents.config.DocumentStorageProperties;
import com.ceci.claimsworkbenchapi.documents.config.GcsCredentialsProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withUnauthorizedRequest;

class GcsAccessTokenProviderTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().findAndAddModules().build();

    @TempDir
    Path tempDir;

    @Test
    void exchangesSignedServiceAccountJwtCachesUntilBufferAndRefreshesBeforeExpiry() throws Exception {
        KeyPair keyPair = generateRsaKeyPair();
        String serviceAccountJson = buildServiceAccountJson(
                "claims-sa@protectyou-proj.iam.gserviceaccount.com",
                "key-id-99",
                keyPair,
                "https://oauth2.googleapis.com/token"
        );

        RestClient.Builder tokenBuilder = RestClient.builder();
        MockRestServiceServer tokenServer = MockRestServiceServer.bindTo(tokenBuilder).build();

        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-23T10:00:00Z"));
        Clock clock = fixedMutableClock(now);

        tokenServer.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> verifyJwtAssertionRequest(req.getBody().toString(), keyPair, "claims-sa@protectyou-proj.iam.gserviceaccount.com"))
                .andRespond(withSuccess("{\"access_token\":\"ya29.sa-first\",\"expires_in\":3600}", MediaType.APPLICATION_JSON));

        tokenServer.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> verifyJwtAssertionRequest(req.getBody().toString(), keyPair, "claims-sa@protectyou-proj.iam.gserviceaccount.com"))
                .andRespond(withSuccess("{\"access_token\":\"ya29.sa-second\",\"expires_in\":3600}", MediaType.APPLICATION_JSON));

        GcsAccessTokenProvider provider = new GcsAccessTokenProvider(
                gcsProps(),
                new GcsCredentialsProperties(serviceAccountJson, "", ""),
                tokenBuilder.build(),
                jsonMapper,
                clock
        );

        assertThat(provider.supportsRefresh()).isTrue();
        assertThat(provider.getAccessToken(false)).isEqualTo("ya29.sa-first");

        // Reuses cached token cleanly at 50 minutes (outside 120s safety buffer)
        now.set(Instant.parse("2026-12-23T10:50:00Z"));
        assertThat(provider.getAccessToken(false)).isEqualTo("ya29.sa-first");

        // Automatically rotates inside the 120s safety buffer (59 minutes)
        now.set(Instant.parse("2026-12-23T10:59:00Z"));
        assertThat(provider.getAccessToken(false)).isEqualTo("ya29.sa-second");

        tokenServer.verify();
    }

    @Test
    void supportsBase64JsonAndCredentialsFileAndRetriesOnceOnGcsUnauthorized() throws Exception {
        KeyPair keyPair = generateRsaKeyPair();
        String rawJson = buildServiceAccountJson(
                "uploader@protectyou-proj.iam.gserviceaccount.com",
                "key-1",
                keyPair,
                "https://oauth2.googleapis.com/token"
        );
        String base64Json = Base64.getEncoder().encodeToString(rawJson.getBytes(StandardCharsets.UTF_8));
        assertThat(new GcsCredentialsProperties(base64Json, "", "").resolveRawJson()).isEqualTo(rawJson.trim());

        Path credsFile = tempDir.resolve("sa-key.json");
        Files.writeString(credsFile, rawJson, StandardCharsets.UTF_8);

        RestClient.Builder tokenBuilder = RestClient.builder();
        MockRestServiceServer tokenServer = MockRestServiceServer.bindTo(tokenBuilder).build();
        tokenServer.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andRespond(withSuccess("{\"access_token\":\"ya29.old\",\"expires_in\":3600}", MediaType.APPLICATION_JSON));
        tokenServer.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andRespond(withSuccess("{\"access_token\":\"ya29.refreshed\",\"expires_in\":3600}", MediaType.APPLICATION_JSON));

        GcsAccessTokenProvider provider = new GcsAccessTokenProvider(
                gcsProps(),
                new GcsCredentialsProperties("", credsFile.toString(), ""),
                tokenBuilder.build(),
                jsonMapper,
                Clock.fixed(Instant.parse("2026-12-23T11:00:00Z"), ZoneOffset.UTC)
        );

        RestClient.Builder gcsBuilder = RestClient.builder().baseUrl("https://storage.googleapis.com");
        MockRestServiceServer gcsServer = MockRestServiceServer.bindTo(gcsBuilder).build();

        UUID claimId = UUID.randomUUID();
        UUID objectId = UUID.randomUUID();
        String expectedKey = "claims/" + claimId + "/" + objectId + "-receipt.pdf";

        gcsServer.expect(requestTo(
                        "https://storage.googleapis.com/upload/storage/v1/b/protectyou-claims-documents/o?uploadType=media&name="
                                + expectedKey))
                .andExpect(req -> assertThat(req.getHeaders().getFirst(HttpHeaders.AUTHORIZATION))
                        .isEqualTo("Bearer ya29.old"))
                .andRespond(withUnauthorizedRequest());

        gcsServer.expect(requestTo(
                        "https://storage.googleapis.com/upload/storage/v1/b/protectyou-claims-documents/o?uploadType=media&name="
                                + expectedKey))
                .andExpect(req -> assertThat(req.getHeaders().getFirst(HttpHeaders.AUTHORIZATION))
                        .isEqualTo("Bearer ya29.refreshed"))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        GcsDocumentStorageAdapter adapter = new GcsDocumentStorageAdapter(gcsProps(), gcsBuilder.build(), provider);
        StoredDocumentObject stored = adapter.store(
                claimId,
                objectId,
                "receipt.pdf",
                "application/pdf",
                "%PDF".getBytes(StandardCharsets.UTF_8)
        );

        assertThat(stored.storageUri()).isEqualTo("gs://protectyou-claims-documents/" + expectedKey);
        tokenServer.verify();
        gcsServer.verify();
    }

    private void verifyJwtAssertionRequest(String formBody, KeyPair keyPair, String expectedIssuer) {
        MultiValueMap<String, String> params = UriComponentsBuilder.newInstance()
                .query(formBody)
                .build(true)
                .getQueryParams();
        assertThat(java.net.URLDecoder.decode(params.getFirst("grant_type"), StandardCharsets.UTF_8))
                .isEqualTo("urn:ietf:params:oauth:grant-type:jwt-bearer");

        String jwt = java.net.URLDecoder.decode(params.getFirst("assertion"), StandardCharsets.UTF_8);
        assertThat(jwt).isNotBlank();
        String[] parts = jwt.split("\\.");
        assertThat(parts).hasSize(3);

        JsonNode header = jsonMapper.readTree(Base64.getUrlDecoder().decode(parts[0]));
        JsonNode claims = jsonMapper.readTree(Base64.getUrlDecoder().decode(parts[1]));
        assertThat(header.path("alg").asString("")).isEqualTo("RS256");
        assertThat(claims.path("iss").asString("")).isEqualTo(expectedIssuer);
        assertThat(claims.path("scope").asString(""))
                .isEqualTo("https://www.googleapis.com/auth/devstorage.read_write");
        assertThat(claims.path("aud").asString("")).isEqualTo("https://oauth2.googleapis.com/token");

        try {
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(keyPair.getPublic());
            verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8));
            assertThat(verifier.verify(Base64.getUrlDecoder().decode(parts[2]))).isTrue();
        } catch (Exception ex) {
            throw new AssertionError("Failed to verify JWT signature", ex);
        }
    }

    private static DocumentStorageProperties gcsProps() {
        return new DocumentStorageProperties(
                DocumentStorageProperties.StorageMode.GCS,
                "./data/claim-documents",
                "protectyou-claims-documents",
                "claims",
                10_485_760L,
                "https://storage.googleapis.com",
                "",
                3_000L,
                15_000L
        );
    }

    private static KeyPair generateRsaKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    private static String buildServiceAccountJson(
            String clientEmail,
            String keyId,
            KeyPair keyPair,
            String tokenUri
    ) {
        String pkcs8Base64 = Base64.getEncoder().encodeToString(keyPair.getPrivate().getEncoded());
        String pem = "-----BEGIN PRIVATE KEY-----\\n" + pkcs8Base64 + "\\n-----END PRIVATE KEY-----\\n";
        return """
                {
                  "type": "service_account",
                  "project_id": "protectyou-proj",
                  "private_key_id": "%s",
                  "private_key": "%s",
                  "client_email": "%s",
                  "token_uri": "%s"
                }
                """.formatted(keyId, pem, clientEmail, tokenUri);
    }

    private static Clock fixedMutableClock(AtomicReference<Instant> nowRef) {
        return new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return nowRef.get();
            }
        };
    }
}
