package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.config.NotificationProperties;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent.DocumentReference;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationType;
import org.junit.jupiter.api.Test;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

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
