package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.config.GmailApiProperties;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withUnauthorizedRequest;

class GmailApiClientTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().findAndAddModules().build();

    @Test
    void exchangesRefreshTokenOnceCachesAcrossSendsAndEncodesBase64UrlMimePayload() throws Exception {
        GmailApiProperties props = new GmailApiProperties(
                "client-123\n",
                "secret-456",
                "refresh-789 ",
                "https://oauth2.googleapis.com/token",
                "https://gmail.googleapis.com/",
                3_000L,
                5_000L
        );
        assertThat(props.clientId()).isEqualTo("client-123");
        assertThat(props.refreshToken()).isEqualTo("refresh-789");
        assertThat(props.apiBaseUrl()).isEqualTo("https://gmail.googleapis.com");

        RestClient.Builder tokenBuilder = RestClient.builder();
        MockRestServiceServer tokenServer = MockRestServiceServer.bindTo(tokenBuilder).build();
        RestClient.Builder apiBuilder = RestClient.builder().baseUrl(props.apiBaseUrl());
        MockRestServiceServer apiServer = MockRestServiceServer.bindTo(apiBuilder).build();

        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-23T10:00:00Z"));
        Clock clock = new Clock() {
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
                return now.get();
            }
        };

        tokenServer.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> {
                    String body = req.getBody().toString();
                    assertThat(body)
                            .contains("client_id=client-123")
                            .contains("client_secret=secret-456")
                            .contains("refresh_token=refresh-789")
                            .contains("grant_type=refresh_token");
                })
                .andRespond(withSuccess(
                        "{\"access_token\":\"ya29.token-1\",\"expires_in\":3600,\"token_type\":\"Bearer\"}",
                        MediaType.APPLICATION_JSON
                ));

        apiServer.expect(requestTo("https://gmail.googleapis.com/gmail/v1/users/me/messages/send"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> {
                    assertThat(req.getHeaders().getFirst(HttpHeaders.AUTHORIZATION))
                            .isEqualTo("Bearer ya29.token-1");
                    JsonNode body = jsonMapper.readTree(req.getBody().toString());
                    String raw = body.path("raw").asText();
                    String decodedMime = new String(Base64.getUrlDecoder().decode(raw), StandardCharsets.UTF_8);
                    assertThat(decodedMime).contains("Subject: First Notice").contains("director@example.com");
                })
                .andRespond(withSuccess("{\"id\":\"msg-1\"}", MediaType.APPLICATION_JSON));

        apiServer.expect(requestTo("https://gmail.googleapis.com/gmail/v1/users/me/messages/send"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> assertThat(req.getHeaders().getFirst(HttpHeaders.AUTHORIZATION))
                        .isEqualTo("Bearer ya29.token-1"))
                .andRespond(withSuccess("{\"id\":\"msg-2\"}", MediaType.APPLICATION_JSON));

        GmailApiClient client = new GmailApiClient(props, apiBuilder.build(), tokenBuilder.build(), jsonMapper, clock);

        client.sendMimeMessage(simpleMime("First Notice"));
        now.set(Instant.parse("2026-12-23T10:30:00Z"));
        client.sendMimeMessage(simpleMime("Second Notice"));

        tokenServer.verify();
        apiServer.verify();
    }

    @Test
    void refreshesAccessTokenOnUnauthorizedAndRetriesSendOnce() throws Exception {
        GmailApiProperties props = new GmailApiProperties(
                "client-123",
                "secret-456",
                "refresh-789",
                "https://oauth2.googleapis.com/token",
                "https://gmail.googleapis.com",
                3_000L,
                5_000L
        );

        RestClient.Builder tokenBuilder = RestClient.builder();
        MockRestServiceServer tokenServer = MockRestServiceServer.bindTo(tokenBuilder).build();
        RestClient.Builder apiBuilder = RestClient.builder().baseUrl(props.apiBaseUrl());
        MockRestServiceServer apiServer = MockRestServiceServer.bindTo(apiBuilder).build();

        tokenServer.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andRespond(withSuccess("{\"access_token\":\"ya29.stale\",\"expires_in\":3600}", MediaType.APPLICATION_JSON));
        tokenServer.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andRespond(withSuccess("{\"access_token\":\"ya29.fresh\",\"expires_in\":3600}", MediaType.APPLICATION_JSON));

        apiServer.expect(requestTo("https://gmail.googleapis.com/gmail/v1/users/me/messages/send"))
                .andExpect(req -> assertThat(req.getHeaders().getFirst(HttpHeaders.AUTHORIZATION))
                        .isEqualTo("Bearer ya29.stale"))
                .andRespond(withUnauthorizedRequest());
        apiServer.expect(requestTo("https://gmail.googleapis.com/gmail/v1/users/me/messages/send"))
                .andExpect(req -> assertThat(req.getHeaders().getFirst(HttpHeaders.AUTHORIZATION))
                        .isEqualTo("Bearer ya29.fresh"))
                .andRespond(withSuccess("{\"id\":\"msg-retried\"}", MediaType.APPLICATION_JSON));

        GmailApiClient client = new GmailApiClient(
                props,
                apiBuilder.build(),
                tokenBuilder.build(),
                jsonMapper,
                Clock.fixed(Instant.parse("2026-12-23T10:00:00Z"), ZoneOffset.UTC)
        );

        client.sendMimeMessage(simpleMime("Retry Notice"));

        tokenServer.verify();
        apiServer.verify();
    }

    @Test
    void failsFastWhenOAuthCredentialsAreIncomplete() throws Exception {
        GmailApiProperties incomplete = new GmailApiProperties(
                "client-only",
                "",
                "refresh-789",
                null,
                null,
                0L,
                0L
        );
        GmailApiClient client = new GmailApiClient(
                incomplete,
                RestClient.builder().build(),
                RestClient.builder().build(),
                jsonMapper,
                Clock.systemUTC()
        );

        assertThatThrownBy(() -> client.sendMimeMessage(simpleMime("Blocked")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GMAIL_API_REFRESH_TOKEN");
    }

    private static MimeMessage simpleMime(String subject) throws Exception {
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
        message.setRecipients(jakarta.mail.Message.RecipientType.TO, InternetAddress.parse("director@example.com"));
        message.setSubject(subject, StandardCharsets.UTF_8.name());
        message.setText("Claim notification body", StandardCharsets.UTF_8.name());
        return message;
    }
}
