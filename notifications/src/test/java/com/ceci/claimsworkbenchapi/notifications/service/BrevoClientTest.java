package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.config.BrevoProperties;
import com.ceci.claimsworkbenchapi.notifications.config.MailProvider;
import com.ceci.claimsworkbenchapi.notifications.config.NotificationProperties;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationType;
import com.ceci.claimsworkbenchapi.notifications.entity.OutboxStatus;
import com.ceci.claimsworkbenchapi.notifications.entity.TransactionalOutbox;
import com.ceci.claimsworkbenchapi.notifications.repository.TransactionalOutboxRepository;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class BrevoClientTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().findAndAddModules().build();

    @Test
    void sendsTransactionalEmailWithCcAndBase64AttachmentsToBrevoV3Endpoint() throws Exception {
        BrevoProperties props = new BrevoProperties(
                "\"xkeysib-secret\"\r\n ",
                "\"tejeswarbharath@gmail.com\"",
                "ProtectYou Claims Workbench",
                "https://api.brevo.com/",
                3_000L,
                5_000L
        );
        assertThat(props.apiKey()).isEqualTo("xkeysib-secret");
        assertThat(props.senderEmail()).isEqualTo("tejeswarbharath@gmail.com");
        assertThat(props.apiBaseUrl()).isEqualTo("https://api.brevo.com");

        RestClient.Builder builder = RestClient.builder().baseUrl(props.apiBaseUrl());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        BrevoClient client = new BrevoClient(props, builder.build());

        byte[] pdfBytes = "%PDF-1.7-CLAIM".getBytes(StandardCharsets.UTF_8);

        server.expect(requestTo("https://api.brevo.com/v3/smtp/email"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(req -> {
                    assertThat(req.getHeaders().getFirst("api-key")).isEqualTo("xkeysib-secret");
                    JsonNode json = jsonMapper.readTree(req.getBody().toString());
                    assertThat(json.path("sender").path("email").asString("")).isEqualTo("tejeswarbharath@gmail.com");
                    assertThat(json.path("sender").path("name").asString("")).isEqualTo("ProtectYou Claims Workbench");
                    assertThat(json.path("to").get(0).path("email").asString("")).isEqualTo("customer@example.com");
                    assertThat(json.path("cc").get(0).path("email").asString("")).isEqualTo("adjuster@protectyou.example");
                    assertThat(json.path("replyTo").path("email").asString("")).isEqualTo("reply@protectyou.example");
                    assertThat(json.path("subject").asString("")).isEqualTo("Claim Repair Assigned");
                    assertThat(json.path("textContent").asString("")).contains("Repair partner details");
                    assertThat(json.path("attachment").get(0).path("name").asString("")).isEqualTo("estimate.pdf");
                    assertThat(Base64.getDecoder().decode(json.path("attachment").get(0).path("content").asString("")))
                            .isEqualTo(pdfBytes);
                })
                .andRespond(withSuccess("{\"messageId\":\"<abc@brevo.com>\"}", MediaType.APPLICATION_JSON));

        client.sendEmail(new BrevoClient.BrevoEmailRequest(
                "",
                "customer@example.com",
                List.of("adjuster@protectyou.example"),
                "reply@protectyou.example",
                "Claim Repair Assigned",
                "Repair partner details enclosed.",
                List.of(new BrevoClient.BrevoAttachment("estimate.pdf", pdfBytes))
        ));

        server.verify();
    }

    @Test
    void deduplicatesCcAgainstToAndSkipsWebpExtensionsOverLocalHttpPipeline() throws Exception {
        AtomicReference<String> capturedHeaderKey = new AtomicReference<>();
        AtomicReference<String> capturedJson = new AtomicReference<>();

        HttpServer localBrevoMock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        localBrevoMock.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        localBrevoMock.createContext("/v3/smtp/email", exchange -> {
            capturedHeaderKey.set(exchange.getRequestHeaders().getFirst("api-key"));
            capturedJson.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"messageId\":\"<local-e2e@brevo.test>\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(201, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        localBrevoMock.start();

        try {
            int port = localBrevoMock.getAddress().getPort();
            BrevoProperties props = new BrevoProperties(
                    "xkeysib-local-e2e",
                    "tejeswarbharath@gmail.com",
                    "ProtectYou Claims Workbench",
                    "http://127.0.0.1:" + port,
                    2_000L,
                    5_000L
            );
            BrevoClient client = new BrevoClient(props);

            UUID claimId = UUID.randomUUID();
            NotificationProperties notifProps = new NotificationProperties(
                    NotificationProperties.Kafka.defaults(false, "claims.notifications", "claims-group"),
                    new NotificationProperties.Mail(true, "noreply@protectyou-insurance.local", "claims-support@protectyou-insurance.local"),
                    new NotificationProperties.Outbox(true, true, 10, 5, 1000L, 10000L, 5000L, 30000L),
                    "https://claimsworkbenchui.netlify.app",
                    "tejeswarbharath@gmail.com",
                    "Finance Team"
            );

            EmailDispatchService dispatchService = new EmailDispatchService(
                    notifProps,
                    null,
                    null,
                    client,
                    MailProvider.BREVO,
                    CircuitBreakerRegistry.ofDefaults(),
                    BulkheadRegistry.ofDefaults(),
                    new SimpleMeterRegistry(),
                    uri -> uri.endsWith(".webp") ? new byte[]{1, 2, 3} : "%PDF-OK".getBytes(StandardCharsets.UTF_8),
                    ""
            );

            List<TransactionalOutbox> store = new ArrayList<>();
            TransactionalOutboxRepository outboxRepo = stubOutboxRepo(store);

            OutboxClaimNotificationPublisher publisher = new OutboxClaimNotificationPublisher(
                    outboxRepo, jsonMapper, notifProps, new SimpleMeterRegistry()
            );
            OutboxRelayService relayService = new OutboxRelayService(
                    outboxRepo, null, dispatchService, jsonMapper, notifProps,
                    TransactionOperations.withoutTransaction(), new SimpleMeterRegistry()
            );

            // Claimant & Adjuster share same email (CUSTOMER_REPAIR_IN_PROGRESS sets adjuster in CC),
            // plus one .webp image (skipped by Brevo attachment whitelist) and one .pdf (included).
            ClaimNotificationEvent event = ClaimNotificationEvent.builder()
                    .eventId(UUID.randomUUID())
                    .type(ClaimNotificationType.CUSTOMER_REPAIR_IN_PROGRESS)
                    .claimId(claimId)
                    .claimStatus("CUSTOMER_CLAIM_PENDING")
                    .claimantName("Maya Lin")
                    .claimantEmail("same.person@gmail.com")
                    .claimAdjusterName("Aarav Adjuster")
                    .claimAdjusterEmail("SAME.PERSON@gmail.com")
                    .partnerRepairCompany("Apex Garage")
                    .documents(List.of(
                            ClaimNotificationEvent.DocumentReference.builder()
                                    .documentId(UUID.randomUUID())
                                    .fileName("damage.webp")
                                    .contentType("image/webp")
                                    .storageUri("gs://bucket/claims/damage.webp")
                                    .build(),
                            ClaimNotificationEvent.DocumentReference.builder()
                                    .documentId(UUID.randomUUID())
                                    .fileName("estimate.pdf")
                                    .contentType("application/pdf")
                                    .storageUri("gs://bucket/claims/estimate.pdf")
                                    .build()
                    ))
                    .occurredAt(Instant.now())
                    .build();

            publisher.publish(event);
            int published = relayService.relayOnce(Instant.now());

            assertThat(published).isEqualTo(1);
            assertThat(store.getFirst().getStatus()).isEqualTo(OutboxStatus.SENT);
            assertThat(capturedHeaderKey.get()).isEqualTo("xkeysib-local-e2e");

            JsonNode sentJson = jsonMapper.readTree(capturedJson.get());
            assertThat(sentJson.path("sender").path("email").asString("")).isEqualTo("tejeswarbharath@gmail.com");
            assertThat(sentJson.path("to").get(0).path("email").asString("")).isEqualTo("same.person@gmail.com");
            // Duplicate CC stripped completely and .local replyTo omitted
            assertThat(sentJson.has("cc")).isFalse();
            assertThat(sentJson.has("replyTo")).isFalse();
            // Only estimate.pdf attached; damage.webp skipped safely while remaining documented in review emails
            assertThat(sentJson.path("attachment")).hasSize(1);
            assertThat(sentJson.path("attachment").get(0).path("name").asString("")).isEqualTo("estimate.pdf");

            ClaimNotificationEvent directorEvent = ClaimNotificationEvent.builder()
                    .eventId(UUID.randomUUID())
                    .type(ClaimNotificationType.DIRECTOR_REVIEW_REQUESTED)
                    .claimId(claimId)
                    .claimStatus("PENDING_DIRECTOR_APPROVAL")
                    .claimantName("Maya Lin")
                    .claimantEmail("maya@example.com")
                    .directorName("Elena Vance")
                    .directorEmail("elena@example.com")
                    .documents(event.documents())
                    .occurredAt(Instant.now())
                    .build();
            publisher.publish(directorEvent);
            assertThat(relayService.relayOnce(Instant.now())).isEqualTo(1);
            JsonNode directorJson = jsonMapper.readTree(capturedJson.get());
            assertThat(directorJson.path("textContent").asString("")).contains("damage.webp").contains("estimate.pdf");
            assertThat(directorJson.path("attachment")).hasSize(1);
            assertThat(directorJson.path("attachment").get(0).path("name").asString("")).isEqualTo("estimate.pdf");
        } finally {
            localBrevoMock.stop(0);
        }
    }

    @Test
    void surfacesBrevoHttp400ValidationErrorToOutboxRetry() throws Exception {
        HttpServer failingBrevoMock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        failingBrevoMock.createContext("/v3/smtp/email", exchange -> {
            byte[] err = "{\"code\":\"invalid_parameter\",\"message\":\"sender is unverified\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(400, err.length);
            exchange.getResponseBody().write(err);
            exchange.close();
        });
        failingBrevoMock.start();

        try {
            int port = failingBrevoMock.getAddress().getPort();
            BrevoClient client = new BrevoClient(new BrevoProperties(
                    "xkeysib-bad", "unverified@gmail.com", "ProtectYou", "http://127.0.0.1:" + port, 2_000L, 5_000L
            ));
            assertThatThrownBy(() -> client.sendEmail(new BrevoClient.BrevoEmailRequest(
                    "", "to@example.com", List.of(), null, "Sub", "Body", List.of()
            )))
                    .isInstanceOf(HttpClientErrorException.BadRequest.class)
                    .hasMessageContaining("sender is unverified");
        } finally {
            failingBrevoMock.stop(0);
        }
    }

    @Test
    void failsFastWhenApiKeyOrVerifiedSenderMissing() {
        BrevoClient missingKey = new BrevoClient(
                new BrevoProperties("", "sender@example.com", "", null, 0L, 0L),
                RestClient.builder().build()
        );
        assertThatThrownBy(() -> missingKey.sendEmail(new BrevoClient.BrevoEmailRequest(
                "", "to@example.com", List.of(), null, "Sub", "Body", List.of()
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("BREVO_API_KEY");

        BrevoClient missingSender = new BrevoClient(
                new BrevoProperties("xkeysib-123", "", "", null, 0L, 0L),
                RestClient.builder().build()
        );
        assertThatThrownBy(() -> missingSender.sendEmail(new BrevoClient.BrevoEmailRequest(
                "", "to@example.com", List.of(), null, "Sub", "Body", List.of()
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("verified Brevo sender email");
    }

    private static TransactionalOutboxRepository stubOutboxRepo(List<TransactionalOutbox> store) {
        return (TransactionalOutboxRepository) Proxy.newProxyInstance(
                TransactionalOutboxRepository.class.getClassLoader(),
                new Class<?>[]{TransactionalOutboxRepository.class},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            case "toString" -> "StubOutboxRepo";
                            default -> null;
                        };
                    }
                    return switch (method.getName()) {
                        case "save", "saveAndFlush" -> {
                            TransactionalOutbox rec = (TransactionalOutbox) args[0];
                            if (rec.getId() == null) {
                                rec.setId(UUID.randomUUID());
                                store.add(rec);
                            }
                            yield rec;
                        }
                        case "findDueForUpdate" -> store.stream()
                                .filter(r -> r.getStatus() == OutboxStatus.PENDING)
                                .toList();
                        case "saveAllAndFlush" -> args[0];
                        default -> null;
                    };
                }
        );
    }
}
