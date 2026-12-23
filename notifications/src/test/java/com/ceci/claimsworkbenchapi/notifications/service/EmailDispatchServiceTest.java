package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.common.exception.ServiceUnavailableException;
import com.ceci.claimsworkbenchapi.common.storage.ClaimAttachmentLoader;
import com.ceci.claimsworkbenchapi.notifications.config.BrevoProperties;
import com.ceci.claimsworkbenchapi.notifications.config.GmailApiProperties;
import com.ceci.claimsworkbenchapi.notifications.config.MailProvider;
import com.ceci.claimsworkbenchapi.notifications.config.NotificationProperties;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent.DocumentReference;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationType;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.mail.BodyPart;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.web.client.RestClient;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EmailDispatchServiceTest {

    private static final UUID CLAIM_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");

    @Test
    void dispatchesDirectorReviewWithDocumentsAndReviewLinkWhenMailEnabled() {
        List<SimpleMailMessage> sentMessages = new ArrayList<>();
        EmailDispatchService service = new EmailDispatchService(
                properties(true),
                recordingMailSender(sentMessages)
        );

        ComposedEmail composed = service.dispatch(baseEvent(ClaimNotificationType.DIRECTOR_REVIEW_REQUESTED).build());

        assertThat(composed.to()).isEqualTo("director@protectyou.example");
        assertThat(composed.cc()).isEmpty();
        assertThat(composed.subject()).contains("Director Approval Required").contains(CLAIM_ID.toString());
        assertThat(composed.body())
                .contains("police-report.pdf")
                .contains("gs://protectyou-claims-documents/claims/" + CLAIM_ID + "/police-report.pdf")
                .contains("https://console.cloud.google.com/storage/browser/protectyou-claims-documents")
                .contains("http://localhost:4200/claims/" + CLAIM_ID + "?action=director-review")
                .contains("USD 12500.00")
                .contains("USD 50000.00");

        assertThat(sentMessages).hasSize(1);
        SimpleMailMessage mail = sentMessages.getFirst();
        assertThat(mail.getFrom()).isEqualTo("noreply@protectyou-insurance.local");
        assertThat(mail.getReplyTo()).isEqualTo("support@protectyou-insurance.local");
        assertThat(mail.getTo()).containsExactly("director@protectyou.example");
        assertThat(mail.getCc()).isNullOrEmpty();
    }

    @Test
    void dispatchesFinanceReviewToConfiguredFinanceRecipient() {
        List<SimpleMailMessage> sentMessages = new ArrayList<>();
        EmailDispatchService service = new EmailDispatchService(
                properties(true),
                recordingMailSender(sentMessages)
        );

        ComposedEmail composed = service.dispatch(
                baseEvent(ClaimNotificationType.FINANCE_REVIEW_REQUESTED)
                        .actionComment("Verified inspection authority and invoice scope.")
                        .actorName("Elena Director")
                        .build()
        );

        assertThat(composed.to()).isEqualTo("finance@protectyou-insurance.local");
        assertThat(composed.subject()).contains("Finance Approval Required");
        assertThat(composed.body())
                .contains("ProtectYou Finance Team")
                .contains("Verified inspection authority and invoice scope.")
                .contains("http://localhost:4200/claims/" + CLAIM_ID + "?action=finance-review")
                .contains("police-report.pdf");
        assertThat(sentMessages).hasSize(1);
    }

    @Test
    void dispatchesCustomerDenialIncludingDenialReasonAndNote() {
        List<SimpleMailMessage> sentMessages = new ArrayList<>();
        EmailDispatchService service = new EmailDispatchService(
                properties(true),
                recordingMailSender(sentMessages)
        );

        ComposedEmail composed = service.dispatch(
                baseEvent(ClaimNotificationType.CUSTOMER_CLAIM_DENIED)
                        .denialReason("Director rejected the claim: Missing police FIR")
                        .actionComment("Missing police FIR")
                        .build()
        );

        assertThat(composed.to()).isEqualTo("customer@example.com");
        assertThat(composed.cc()).isEmpty();
        assertThat(composed.subject()).contains("Denied");
        assertThat(composed.body())
                .contains("Denial Reason: Director rejected the claim: Missing police FIR")
                .contains("Reviewer Note: Missing police FIR")
                .contains("Alex Claimant");
        assertThat(sentMessages).hasSize(1);
    }

    @Test
    void dispatchesPartnerRepairWorkOrderWithDocuments() {
        List<SimpleMailMessage> sentMessages = new ArrayList<>();
        EmailDispatchService service = new EmailDispatchService(
                properties(true),
                recordingMailSender(sentMessages)
        );

        ComposedEmail composed = service.dispatch(baseEvent(ClaimNotificationType.PARTNER_REPAIR_DISPATCHED).build());

        assertThat(composed.to()).isEqualTo("dispatch@apexauto.example");
        assertThat(composed.subject()).contains("Repair Work Order").contains("Apex Auto Body");
        assertThat(composed.body())
                .contains("+1-555-0101")
                .contains("USD 12500.00")
                .contains("police-report.pdf");
        assertThat(sentMessages).hasSize(1);
    }

    @Test
    void dispatchesCustomerRepairInProgressWithAdjusterCopiedInCc() {
        List<SimpleMailMessage> sentMessages = new ArrayList<>();
        EmailDispatchService service = new EmailDispatchService(
                properties(true),
                recordingMailSender(sentMessages)
        );

        ComposedEmail composed = service.dispatch(baseEvent(ClaimNotificationType.CUSTOMER_REPAIR_IN_PROGRESS).build());

        assertThat(composed.to()).isEqualTo("customer@example.com");
        assertThat(composed.cc()).containsExactly("adjuster@protectyou.example");
        assertThat(composed.body())
                .contains("Apex Auto Body")
                .contains("Sam Mechanic")
                .contains("+1-555-0199")
                .contains("dispatch@apexauto.example")
                .contains("742 Garage Way, Austin, TX 78701");

        assertThat(sentMessages).hasSize(1);
        assertThat(sentMessages.getFirst().getTo()).containsExactly("customer@example.com");
        assertThat(sentMessages.getFirst().getCc()).containsExactly("adjuster@protectyou.example");
    }

    @Test
    void dispatchesCustomerClaimCompletedNotification() {
        List<SimpleMailMessage> sentMessages = new ArrayList<>();
        EmailDispatchService service = new EmailDispatchService(
                properties(true),
                recordingMailSender(sentMessages)
        );

        ComposedEmail composed = service.dispatch(
                baseEvent(ClaimNotificationType.CUSTOMER_CLAIM_COMPLETED)
                        .actionComment("Final repair invoice settled and vehicle handed over.")
                        .build()
        );

        assertThat(composed.to()).isEqualTo("customer@example.com");
        assertThat(composed.cc()).isEmpty();
        assertThat(composed.subject()).contains("Claim Complete");
        assertThat(composed.body())
                .contains("Customer Claim Successful")
                .contains("Final repair invoice settled and vehicle handed over.");
        assertThat(sentMessages).hasSize(1);
    }

    @Test
    void skipsJavaMailSenderInDryRunModeEvenWhenSenderIsNull() {
        EmailDispatchService service = new EmailDispatchService(properties(false), (JavaMailSender) null);

        ComposedEmail composed = service.dispatch(baseEvent(ClaimNotificationType.CUSTOMER_REPAIR_IN_PROGRESS).build());

        assertThat(composed.to()).isEqualTo("customer@example.com");
        assertThat(composed.cc()).containsExactly("adjuster@protectyou.example");
    }

    @Test
    void throwsWhenMailEnabledWithoutJavaMailSenderOrMissingRecipient() {
        EmailDispatchService noSender = new EmailDispatchService(properties(true), (JavaMailSender) null);
        assertThatThrownBy(() -> noSender.dispatch(baseEvent(ClaimNotificationType.DIRECTOR_REVIEW_REQUESTED).build()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JavaMailSender");

        EmailDispatchService missingRecipient = new EmailDispatchService(properties(false), (JavaMailSender) null);
        assertThatThrownBy(() -> missingRecipient.dispatch(
                baseEvent(ClaimNotificationType.DIRECTOR_REVIEW_REQUESTED)
                        .directorEmail("   ")
                        .build()
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Recipient email is missing");
    }

    @Test
    void attachesStoredDocumentsAcrossAllWorkflowNotificationTypesAndFallsBackFromToSmtpUsername() throws Exception {
        List<MimeMessage> mimeMessages = new ArrayList<>();
        JavaMailSender mimeSender = (JavaMailSender) Proxy.newProxyInstance(
                JavaMailSender.class.getClassLoader(),
                new Class<?>[]{JavaMailSender.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "createMimeMessage" -> new MimeMessage(Session.getInstance(new Properties()));
                    case "send" -> {
                        if (args != null && args[0] instanceof MimeMessage mime) {
                            mimeMessages.add(mime);
                        }
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                }
        );

        byte[] pdfBytes = "%PDF-1.7-EVIDENCE".getBytes(StandardCharsets.UTF_8);
        ClaimAttachmentLoader attachmentLoader = storageUri -> pdfBytes;

        EmailDispatchService service = new EmailDispatchService(
                properties(true),
                mimeSender,
                CircuitBreakerRegistry.ofDefaults(),
                BulkheadRegistry.ofDefaults(),
                new SimpleMeterRegistry(),
                attachmentLoader,
                "claims.mailer@gmail.com"
        );

        for (ClaimNotificationType type : ClaimNotificationType.values()) {
            ComposedEmail composed = service.dispatch(
                    baseEvent(type)
                            .denialReason("Director rejected the claim: Missing police FIR")
                            .actionComment("Reviewed evidence")
                            .build()
            );
            assertThat(composed.attachedFileNames()).containsExactly("police-report.pdf");
        }

        assertThat(mimeMessages).hasSize(ClaimNotificationType.values().length);
        for (MimeMessage mime : mimeMessages) {
            assertThat(mime.getFrom()[0].toString()).contains("claims.mailer@gmail.com");
            List<BodyPart> attachments = extractAttachments((Multipart) mime.getContent());
            assertThat(attachments).hasSize(1);
            assertThat(attachments.getFirst().getFileName()).isEqualTo("police-report.pdf");
            assertThat(attachments.getFirst().getInputStream().readAllBytes()).isEqualTo(pdfBytes);
        }

        EmailDispatchService transientStorageFailureService = new EmailDispatchService(
                properties(true),
                mimeSender,
                CircuitBreakerRegistry.ofDefaults(),
                BulkheadRegistry.ofDefaults(),
                new SimpleMeterRegistry(),
                uri -> {
                    throw new ServiceUnavailableException("Storage circuit open");
                },
                "claims.mailer@gmail.com"
        );

        assertThatThrownBy(() -> transientStorageFailureService.dispatch(
                baseEvent(ClaimNotificationType.DIRECTOR_REVIEW_REQUESTED).build()
        ))
                .isInstanceOf(EmailDispatchTransientException.class)
                .hasMessageContaining("police-report.pdf");
    }

    @Test
    void dispatchesEmailAndAttachmentsThroughBrevoHttpApiEvenWhenJavaMailSenderIsNull() {
        List<BrevoClient.BrevoEmailRequest> sentViaBrevo = new ArrayList<>();
        BrevoProperties brevoProps = new BrevoProperties(
                "xkeysib-1", "tejeswarbharath@gmail.com", "ProtectYou", null, 3_000L, 5_000L
        );
        BrevoClient recordingClient = new BrevoClient(brevoProps, RestClient.builder().build()) {
            @Override
            public void sendEmail(BrevoEmailRequest request) {
                sentViaBrevo.add(request);
            }
        };

        byte[] pdfBytes = "%PDF-1.7-BREVO".getBytes(StandardCharsets.UTF_8);
        EmailDispatchService brevoService = new EmailDispatchService(
                properties(true),
                null,
                null,
                recordingClient,
                MailProvider.BREVO,
                CircuitBreakerRegistry.ofDefaults(),
                BulkheadRegistry.ofDefaults(),
                new SimpleMeterRegistry(),
                uri -> pdfBytes,
                ""
        );

        ComposedEmail composed = brevoService.dispatch(
                baseEvent(ClaimNotificationType.CUSTOMER_REPAIR_IN_PROGRESS).build()
        );

        assertThat(composed.to()).isEqualTo("customer@example.com");
        assertThat(composed.cc()).containsExactly("adjuster@protectyou.example");
        assertThat(composed.attachedFileNames()).containsExactly("police-report.pdf");
        assertThat(sentViaBrevo).hasSize(1);
        BrevoClient.BrevoEmailRequest req = sentViaBrevo.getFirst();
        assertThat(req.to()).isEqualTo("customer@example.com");
        assertThat(req.cc()).containsExactly("adjuster@protectyou.example");
        assertThat(req.attachments()).hasSize(1);
        assertThat(req.attachments().getFirst().fileName()).isEqualTo("police-report.pdf");
        assertThat(req.attachments().getFirst().bytes()).isEqualTo(pdfBytes);
    }

    @Test
    void dispatchesEmailAndAttachmentsThroughGmailApiEvenWhenJavaMailSenderIsNull() throws Exception {
        List<MimeMessage> sentViaGmailApi = new ArrayList<>();
        GmailApiProperties gmailProps = new GmailApiProperties(
                "client-1", "secret-1", "refresh-1", null, null, 3_000L, 5_000L
        );
        GmailApiClient recordingClient = new GmailApiClient(
                gmailProps,
                RestClient.builder().build(),
                RestClient.builder().build(),
                tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build(),
                java.time.Clock.systemUTC()
        ) {
            @Override
            public void sendMimeMessage(MimeMessage mimeMessage) {
                sentViaGmailApi.add(mimeMessage);
            }
        };

        byte[] pdfBytes = "%PDF-1.7-GMAIL".getBytes(StandardCharsets.UTF_8);
        EmailDispatchService gmailService = new EmailDispatchService(
                properties(true),
                null,
                recordingClient,
                MailProvider.GMAIL_API,
                CircuitBreakerRegistry.ofDefaults(),
                BulkheadRegistry.ofDefaults(),
                new SimpleMeterRegistry(),
                uri -> pdfBytes,
                ""
        );

        ComposedEmail composed = gmailService.dispatch(
                baseEvent(ClaimNotificationType.CUSTOMER_REPAIR_IN_PROGRESS).build()
        );

        assertThat(composed.to()).isEqualTo("customer@example.com");
        assertThat(composed.cc()).containsExactly("adjuster@protectyou.example");
        assertThat(composed.attachedFileNames()).containsExactly("police-report.pdf");
        assertThat(sentViaGmailApi).hasSize(1);
        MimeMessage sentMime = sentViaGmailApi.getFirst();
        // Default .local placeholder is omitted in gmail-api mode so Gmail populates the authenticated sender
        assertThat(sentMime.getFrom()).isNull();
        List<BodyPart> attachments = extractAttachments((Multipart) sentMime.getContent());
        assertThat(attachments).hasSize(1);
        assertThat(attachments.getFirst().getFileName()).isEqualTo("police-report.pdf");
    }

    private static List<BodyPart> extractAttachments(Multipart multipart) throws Exception {
        List<BodyPart> attachments = new ArrayList<>();
        for (int i = 0; i < multipart.getCount(); i++) {
            BodyPart part = multipart.getBodyPart(i);
            if (Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition()) || part.getFileName() != null) {
                attachments.add(part);
            } else if (part.getContent() instanceof Multipart nested) {
                attachments.addAll(extractAttachments(nested));
            }
        }
        return attachments;
    }

    @Test
    void tripsEmailCircuitBreakerOpenAndSignalsRetryWithoutCallingSmtp() {
        AtomicInteger sendAttempts = new AtomicInteger(0);
        JavaMailSender failingSender = (JavaMailSender) Proxy.newProxyInstance(
                JavaMailSender.class.getClassLoader(),
                new Class<?>[]{JavaMailSender.class},
                (proxy, method, args) -> {
                    if ("send".equals(method.getName())) {
                        sendAttempts.incrementAndGet();
                        throw new MailSendException("SMTP server unreachable");
                    }
                    throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                }
        );

        CircuitBreakerRegistry cbRegistry = CircuitBreakerRegistry.of(
                CircuitBreakerConfig.custom()
                        .slidingWindowSize(3)
                        .minimumNumberOfCalls(3)
                        .failureRateThreshold(50.0f)
                        .waitDurationInOpenState(Duration.ofSeconds(30))
                        .build()
        );
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();

        EmailDispatchService resilientService = new EmailDispatchService(
                properties(true),
                failingSender,
                cbRegistry,
                BulkheadRegistry.ofDefaults(),
                metrics
        );
        ClaimNotificationEvent event = baseEvent(ClaimNotificationType.CUSTOMER_CLAIM_COMPLETED).build();

        // 3 SMTP failures propagate retryable MailSendException and trip the circuit breaker open
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> resilientService.dispatch(event))
                    .isInstanceOf(MailSendException.class);
        }
        assertThat(sendAttempts.get()).isEqualTo(3);
        CircuitBreaker cb = cbRegistry.circuitBreaker(EmailDispatchService.RESILIENCE_INSTANCE);
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        // 4th attempt short-circuits immediately with EmailDispatchTransientException(CIRCUIT_OPEN)
        assertThatThrownBy(() -> resilientService.dispatch(event))
                .isInstanceOf(EmailDispatchTransientException.class)
                .satisfies(ex -> {
                    EmailDispatchTransientException transientEx = (EmailDispatchTransientException) ex;
                    assertThat(transientEx.getReason())
                            .isEqualTo(EmailDispatchTransientException.FailureReason.CIRCUIT_OPEN);
                    assertThat(transientEx.getClaimId()).isEqualTo(CLAIM_ID);
                });
        assertThat(sendAttempts.get()).isEqualTo(3);
        assertThat(metrics.get("claims.notifications.email.fallback").counter().count()).isEqualTo(4.0d);
    }

    @Test
    void enforcesEmailBulkheadConcurrencyLimitAndSignalsStructuredRetry() throws Exception {
        CountDownLatch inFlightStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        List<SimpleMailMessage> sent = new ArrayList<>();

        JavaMailSender slowSender = (JavaMailSender) Proxy.newProxyInstance(
                JavaMailSender.class.getClassLoader(),
                new Class<?>[]{JavaMailSender.class},
                (proxy, method, args) -> {
                    if ("send".equals(method.getName()) && args != null && args[0] instanceof SimpleMailMessage simple) {
                        inFlightStarted.countDown();
                        try {
                            assertThat(releaseFirst.await(5, TimeUnit.SECONDS)).isTrue();
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                        }
                        synchronized (sent) {
                            sent.add(simple);
                        }
                        return null;
                    }
                    throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                }
        );

        BulkheadRegistry bulkheadRegistry = BulkheadRegistry.of(
                BulkheadConfig.custom()
                        .maxConcurrentCalls(1)
                        .maxWaitDuration(Duration.ZERO)
                        .build()
        );
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();

        EmailDispatchService boundedService = new EmailDispatchService(
                properties(true),
                slowSender,
                CircuitBreakerRegistry.ofDefaults(),
                bulkheadRegistry,
                metrics
        );
        ClaimNotificationEvent event = baseEvent(ClaimNotificationType.DIRECTOR_REVIEW_REQUESTED).build();

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<ComposedEmail> first = pool.submit(() -> boundedService.dispatch(event));
            assertThat(inFlightStarted.await(5, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> boundedService.dispatch(event))
                    .isInstanceOf(EmailDispatchTransientException.class)
                    .satisfies(ex -> assertThat(((EmailDispatchTransientException) ex).getReason())
                            .isEqualTo(EmailDispatchTransientException.FailureReason.BULKHEAD_FULL));
            assertThat(metrics.get("claims.notifications.email.fallback").counter().count()).isEqualTo(1.0d);

            releaseFirst.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS).to()).isEqualTo("director@protectyou.example");
            assertThat(sent).hasSize(1);
        } finally {
            releaseFirst.countDown();
            pool.shutdownNow();
        }
    }

    private static NotificationProperties properties(boolean mailEnabled) {
        return new NotificationProperties(
                NotificationProperties.Kafka.defaults(false, "claims.notifications", "claims-group"),
                new NotificationProperties.Mail(mailEnabled, "noreply@protectyou-insurance.local", "support@protectyou-insurance.local"),
                null,
                "http://localhost:4200/",
                "finance@protectyou-insurance.local",
                "ProtectYou Finance Team"
        );
    }

    private static JavaMailSender recordingMailSender(List<SimpleMailMessage> sink) {
        return (JavaMailSender) Proxy.newProxyInstance(
                JavaMailSender.class.getClassLoader(),
                new Class<?>[]{JavaMailSender.class},
                (proxy, method, args) -> {
                    if ("send".equals(method.getName()) && args != null && args.length == 1) {
                        if (args[0] instanceof SimpleMailMessage simple) {
                            sink.add(simple);
                            return null;
                        }
                        if (args[0] instanceof SimpleMailMessage[] batch) {
                            sink.addAll(List.of(batch));
                            return null;
                        }
                    }
                    throw new UnsupportedOperationException("Unexpected JavaMailSender method: " + method.getName());
                }
        );
    }

    static ClaimNotificationEvent.ClaimNotificationEventBuilder baseEvent(ClaimNotificationType type) {
        return ClaimNotificationEvent.builder()
                .eventId(UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"))
                .type(type)
                .claimId(CLAIM_ID)
                .claimStatus("PENDING_DIRECTOR_APPROVAL")
                .marketCode("US")
                .currencyCode("USD")
                .claimantName("Alex Claimant")
                .claimantEmail("customer@example.com")
                .claimantContactNumber("+1-555-0101")
                .insuranceName("ProtectYou Auto Premier")
                .insuranceType("PLATINUM_TIER")
                .claimingAsset("CARS")
                .incidentType("ROAD_ACCIDENT")
                .incidentLocation("I-35 Exit 234, Austin TX")
                .settlementType("CASHLESS_GARAGE_REPAIR")
                .estimatedTotalRepairCosts(new BigDecimal("12500.00"))
                .totalInsuredSum(new BigDecimal("50000.00"))
                .directorName("Elena Director")
                .directorEmail("director@protectyou.example")
                .claimAdjusterName("Jordan Adjuster")
                .claimAdjusterEmail("adjuster@protectyou.example")
                .partnerRepairCompany("Apex Auto Body")
                .repairContactName("Sam Mechanic")
                .repairContactNumber("+1-555-0199")
                .repairContactEmail("dispatch@apexauto.example")
                .repairCompanyFullAddress("742 Garage Way, Austin, TX 78701")
                .actorName("Jordan Adjuster")
                .documents(List.of(
                        DocumentReference.builder()
                                .documentId(UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc"))
                                .fileName("police-report.pdf")
                                .contentType("application/pdf")
                                .sizeBytes(2048L)
                                .storageUri("gs://protectyou-claims-documents/claims/" + CLAIM_ID + "/police-report.pdf")
                                .consoleUrl("https://console.cloud.google.com/storage/browser/protectyou-claims-documents")
                                .build()
                ))
                .occurredAt(Instant.parse("2026-12-22T07:00:00Z"));
    }
}
