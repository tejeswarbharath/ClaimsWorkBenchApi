package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import com.ceci.claimsworkbenchapi.common.exception.ServiceUnavailableException;
import com.ceci.claimsworkbenchapi.common.storage.ClaimAttachmentLoader;
import com.ceci.claimsworkbenchapi.notifications.config.MailProvider;
import com.ceci.claimsworkbenchapi.notifications.config.NotificationProperties;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent.DocumentReference;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.function.Supplier;

@Slf4j
@Service
public class EmailDispatchService {

    public static final String RESILIENCE_INSTANCE = "emailDispatch";
    private static final String LOCAL_DEFAULT_FROM = "noreply@protectyou-insurance.local";

    private final NotificationProperties properties;
    private final JavaMailSender mailSender;
    private final GmailApiClient gmailApiClient;
    private final BrevoClient brevoClient;
    private final MailProvider mailProvider;
    private final CircuitBreaker emailCircuitBreaker;
    private final Bulkhead emailBulkhead;
    private final Counter fallbackCounter;
    private final ClaimAttachmentLoader attachmentLoader;
    private final String smtpUsername;

    @Autowired
    public EmailDispatchService(
            NotificationProperties properties,
            ObjectProvider<JavaMailSender> mailSenderProvider,
            ObjectProvider<GmailApiClient> gmailApiClientProvider,
            ObjectProvider<BrevoClient> brevoClientProvider,
            ObjectProvider<CircuitBreakerRegistry> circuitBreakerRegistryProvider,
            ObjectProvider<BulkheadRegistry> bulkheadRegistryProvider,
            ObjectProvider<MeterRegistry> meterRegistryProvider,
            ObjectProvider<ClaimAttachmentLoader> attachmentLoaderProvider,
            @Value("${spring.mail.username:}") String smtpUsername,
            @Value("${app.notifications.mail.provider:smtp}") String mailProviderValue
    ) {
        this(
                properties,
                mailSenderProvider.getIfAvailable(),
                gmailApiClientProvider.getIfAvailable(),
                brevoClientProvider.getIfAvailable(),
                MailProvider.fromProperty(mailProviderValue),
                circuitBreakerRegistryProvider.getIfAvailable(CircuitBreakerRegistry::ofDefaults),
                bulkheadRegistryProvider.getIfAvailable(BulkheadRegistry::ofDefaults),
                meterRegistryProvider.getIfAvailable(SimpleMeterRegistry::new),
                attachmentLoaderProvider.getIfAvailable(),
                smtpUsername
        );
    }

    public EmailDispatchService(NotificationProperties properties, JavaMailSender mailSender) {
        this(
                properties,
                mailSender,
                CircuitBreakerRegistry.ofDefaults(),
                BulkheadRegistry.ofDefaults(),
                new SimpleMeterRegistry(),
                null,
                ""
        );
    }

    public EmailDispatchService(
            NotificationProperties properties,
            JavaMailSender mailSender,
            CircuitBreakerRegistry circuitBreakerRegistry,
            BulkheadRegistry bulkheadRegistry,
            MeterRegistry meterRegistry
    ) {
        this(
                properties,
                mailSender,
                circuitBreakerRegistry,
                bulkheadRegistry,
                meterRegistry,
                null,
                ""
        );
    }

    public EmailDispatchService(
            NotificationProperties properties,
            JavaMailSender mailSender,
            CircuitBreakerRegistry circuitBreakerRegistry,
            BulkheadRegistry bulkheadRegistry,
            MeterRegistry meterRegistry,
            ClaimAttachmentLoader attachmentLoader,
            String smtpUsername
    ) {
        this(
                properties,
                mailSender,
                null,
                null,
                MailProvider.SMTP,
                circuitBreakerRegistry,
                bulkheadRegistry,
                meterRegistry,
                attachmentLoader,
                smtpUsername
        );
    }

    public EmailDispatchService(
            NotificationProperties properties,
            JavaMailSender mailSender,
            GmailApiClient gmailApiClient,
            MailProvider mailProvider,
            CircuitBreakerRegistry circuitBreakerRegistry,
            BulkheadRegistry bulkheadRegistry,
            MeterRegistry meterRegistry,
            ClaimAttachmentLoader attachmentLoader,
            String smtpUsername
    ) {
        this(
                properties,
                mailSender,
                gmailApiClient,
                null,
                mailProvider,
                circuitBreakerRegistry,
                bulkheadRegistry,
                meterRegistry,
                attachmentLoader,
                smtpUsername
        );
    }

    public EmailDispatchService(
            NotificationProperties properties,
            JavaMailSender mailSender,
            GmailApiClient gmailApiClient,
            BrevoClient brevoClient,
            MailProvider mailProvider,
            CircuitBreakerRegistry circuitBreakerRegistry,
            BulkheadRegistry bulkheadRegistry,
            MeterRegistry meterRegistry,
            ClaimAttachmentLoader attachmentLoader,
            String smtpUsername
    ) {
        this.properties = Objects.requireNonNull(properties, "NotificationProperties must not be null");
        this.mailSender = mailSender;
        this.gmailApiClient = gmailApiClient;
        this.brevoClient = brevoClient;
        this.mailProvider = Objects.requireNonNull(mailProvider, "MailProvider must not be null");
        CircuitBreakerRegistry cbRegistry = Objects.requireNonNull(
                circuitBreakerRegistry,
                "CircuitBreakerRegistry must not be null"
        );
        BulkheadRegistry bhRegistry = Objects.requireNonNull(
                bulkheadRegistry,
                "BulkheadRegistry must not be null"
        );
        MeterRegistry registry = Objects.requireNonNull(meterRegistry, "MeterRegistry must not be null");

        this.emailCircuitBreaker = cbRegistry.circuitBreaker(RESILIENCE_INSTANCE);
        this.emailBulkhead = bhRegistry.bulkhead(RESILIENCE_INSTANCE);
        this.fallbackCounter = Counter.builder("claims.notifications.email.fallback")
                .description("Number of email dispatch fallback or transient failure activations")
                .register(registry);
        this.attachmentLoader = attachmentLoader;
        this.smtpUsername = trimToEmpty(smtpUsername);
    }

    public ComposedEmail dispatch(ClaimNotificationEvent event) {
        ComposedEmail composed = composeEmail(event);
        if (composed.to() == null || composed.to().isBlank()) {
            throw new IllegalStateException("Recipient email is missing for notification " + event.type()
                    + " on claim " + event.claimId());
        }

        List<String> expectedAttachmentNames = event.documents().stream()
                .map(DocumentReference::fileName)
                .filter(EmailDispatchService::hasText)
                .toList();
        composed = composed.withAttachedFileNames(expectedAttachmentNames);

        if (properties.mail().enabled()) {
            String fromAddress = resolveFromAddress();
            List<LoadedAttachment> attachments = loadAttachments(event);

            if (mailProvider == MailProvider.BREVO) {
                if (brevoClient == null) {
                    throw new IllegalStateException(
                            "Mail provider brevo is selected, but no BrevoClient bean is configured"
                    );
                }
                List<BrevoClient.BrevoAttachment> brevoAttachments = attachments.stream()
                        .map(att -> new BrevoClient.BrevoAttachment(att.fileName(), att.bytes()))
                        .toList();
                String brevoSender = LOCAL_DEFAULT_FROM.equalsIgnoreCase(fromAddress) ? "" : fromAddress;
                String replyTo = resolvePublicReplyTo();
                BrevoClient.BrevoEmailRequest brevoRequest = new BrevoClient.BrevoEmailRequest(
                        brevoSender,
                        composed.to(),
                        composed.cc(),
                        replyTo,
                        composed.subject(),
                        composed.body(),
                        brevoAttachments
                );
                ComposedEmail finalComposed = composed;
                sendWithResilience(event, finalComposed, () -> brevoClient.sendEmail(brevoRequest));
                composed = finalComposed.withAttachedFileNames(
                        attachments.stream().map(LoadedAttachment::fileName).toList()
                );
            } else if (mailProvider == MailProvider.GMAIL_API) {
                if (gmailApiClient == null) {
                    throw new IllegalStateException(
                            "Mail provider gmail-api is selected, but no GmailApiClient bean is configured"
                    );
                }
                MimeMessage mimeMessage = toMimeMailMessage(composed, fromAddress, attachments, false);
                ComposedEmail finalComposed = composed;
                sendWithResilience(event, finalComposed, () -> gmailApiClient.sendMimeMessage(mimeMessage));
                composed = finalComposed.withAttachedFileNames(
                        attachments.stream().map(LoadedAttachment::fileName).toList()
                );
            } else {
                if (mailSender == null) {
                    throw new IllegalStateException("Mail dispatch is enabled, but no JavaMailSender bean is configured");
                }
                if (!attachments.isEmpty()) {
                    MimeMessage mimeMessage = toMimeMailMessage(composed, fromAddress, attachments, true);
                    ComposedEmail finalComposed = composed;
                    sendWithResilience(event, finalComposed, () -> mailSender.send(mimeMessage));
                    composed = finalComposed.withAttachedFileNames(
                            attachments.stream().map(LoadedAttachment::fileName).toList()
                    );
                } else {
                    SimpleMailMessage message = toSimpleMailMessage(composed, fromAddress);
                    ComposedEmail finalComposed = composed;
                    sendWithResilience(event, finalComposed, () -> mailSender.send(message));
                }
            }
            log.info("Dispatched {} email via {} for claim {} to={} cc={} attachments={}",
                    composed.type(), mailProvider, event.claimId(), composed.to(), composed.cc(),
                    composed.attachedFileNames().size());
        } else {
            log.info("[Mail Dry-Run] type={} claimId={} to={} cc={} attachments={} subject=\"{}\"",
                    composed.type(), event.claimId(), composed.to(), composed.cc(),
                    composed.attachedFileNames().size(), composed.subject());
        }

        return composed;
    }

    private void sendWithResilience(
            ClaimNotificationEvent event,
            ComposedEmail composed,
            Runnable sendAction
    ) {
        Supplier<Void> protectedCall = Bulkhead.decorateSupplier(
                emailBulkhead,
                CircuitBreaker.decorateSupplier(emailCircuitBreaker, () -> {
                    sendAction.run();
                    return null;
                })
        );
        try {
            protectedCall.get();
        } catch (CallNotPermittedException ex) {
            fallbackCounter.increment();
            log.warn("[Email Fallback] CircuitBreaker '{}' is OPEN for type={} claimId={}",
                    emailCircuitBreaker.getName(), composed.type(), event.claimId());
            throw new EmailDispatchTransientException(
                    event.claimId(),
                    composed.type(),
                    EmailDispatchTransientException.FailureReason.CIRCUIT_OPEN,
                    "Email dispatch circuit breaker is open; deferring to retry pipeline",
                    ex
            );
        } catch (BulkheadFullException ex) {
            fallbackCounter.increment();
            log.warn("[Email Fallback] Bulkhead '{}' is FULL for type={} claimId={}",
                    emailBulkhead.getName(), composed.type(), event.claimId());
            throw new EmailDispatchTransientException(
                    event.claimId(),
                    composed.type(),
                    EmailDispatchTransientException.FailureReason.BULKHEAD_FULL,
                    "Email dispatch concurrency limit reached; deferring to retry pipeline",
                    ex
            );
        } catch (RuntimeException ex) {
            fallbackCounter.increment();
            log.warn("[Email Fallback] Mail dispatch ({}) failed for type={} claimId={}; propagating retry signal",
                    mailProvider, composed.type(), event.claimId(), ex);
            throw ex;
        }
    }

    public ComposedEmail composeEmail(ClaimNotificationEvent event) {
        Objects.requireNonNull(event, "ClaimNotificationEvent must not be null");
        Objects.requireNonNull(event.type(), "ClaimNotificationType must not be null");
        Objects.requireNonNull(event.claimId(), "claimId must not be null");

        return switch (event.type()) {
            case DIRECTOR_REVIEW_REQUESTED -> composeDirectorReview(event);
            case FINANCE_REVIEW_REQUESTED -> composeFinanceReview(event);
            case CUSTOMER_CLAIM_DENIED -> composeCustomerDenied(event);
            case PARTNER_REPAIR_DISPATCHED -> composePartnerRepair(event);
            case CUSTOMER_REPAIR_IN_PROGRESS -> composeCustomerRepairInProgress(event);
            case CUSTOMER_CLAIM_COMPLETED -> composeCustomerCompleted(event);
        };
    }

    private ComposedEmail composeDirectorReview(ClaimNotificationEvent event) {
        String reviewUrl = resolveReviewUrl(event, "director-review");
        String subject = "[ProtectYou Claims] Director Approval Required — Claim " + event.claimId()
                + " (" + safe(event.claimantName()) + ")";
        String body = """
                Hello %s,

                A claim has been submitted by Adjuster/Staff (%s) and requires your Director review.

                %s
                %s
                Review & Approve/Reject Link: %s
                """.formatted(
                fallback(event.directorName(), "Director"),
                fallback(event.actorName(), fallback(event.claimAdjusterName(), "Claim Handler")),
                buildClaimSummaryBlock(event),
                buildDocumentSection(event.documents()),
                reviewUrl
        ).stripTrailing() + "\n";

        return new ComposedEmail(event.type(), trimToEmpty(event.directorEmail()), List.of(), subject, body);
    }

    private ComposedEmail composeFinanceReview(ClaimNotificationEvent event) {
        String reviewUrl = resolveReviewUrl(event, "finance-review");
        String subject = "[ProtectYou Claims] Finance Approval Required — Claim " + event.claimId()
                + " (" + safe(event.claimantName()) + ")";
        String commentSection = hasText(event.actionComment())
                ? "\nDirector Note: " + event.actionComment().trim() + "\n"
                : "";
        String body = """
                Hello %s,

                Claim %s was approved by Director (%s) and now requires Finance sign-off.
                %s
                %s
                %s
                Review & Approve/Reject Link: %s
                """.formatted(
                fallback(properties.financeRecipientName(), "ProtectYou Finance Team"),
                event.claimId(),
                fallback(event.actorName(), fallback(event.directorName(), "Director")),
                commentSection,
                buildClaimSummaryBlock(event),
                buildDocumentSection(event.documents()),
                reviewUrl
        ).stripTrailing() + "\n";

        return new ComposedEmail(event.type(), properties.financeRecipientEmail(), List.of(), subject, body);
    }

    private ComposedEmail composeCustomerDenied(ClaimNotificationEvent event) {
        String reviewUrl = resolveReviewUrl(event, null);
        String subject = "[ProtectYou Insurance] Claim Update — Claim " + event.claimId() + " Denied";
        String noteLine = hasText(event.actionComment())
                ? "Reviewer Note: " + event.actionComment().trim() + "\n"
                : "";
        String body = """
                Dear %s,

                We regret to inform you that your insurance claim %s has been denied.

                Denial Reason: %s
                %s
                Policy & Claim Summary:
                - Insurance Plan: %s (%s)
                - Claiming Asset: %s
                - Incident: %s at %s
                - Estimated Repair Cost: %s

                You can review your claim details at: %s
                """.formatted(
                fallback(event.claimantName(), "Customer"),
                event.claimId(),
                fallback(event.denialReason(), "Claim did not meet approval requirements."),
                noteLine,
                safe(event.insuranceName()),
                safe(event.insuranceType()),
                safe(event.claimingAsset()),
                safe(event.incidentType()),
                safe(event.incidentLocation()),
                formatAmount(event.currencyCode(), event.estimatedTotalRepairCosts()),
                reviewUrl
        ).stripTrailing() + "\n";

        return new ComposedEmail(event.type(), trimToEmpty(event.claimantEmail()), List.of(), subject, body);
    }

    private ComposedEmail composePartnerRepair(ClaimNotificationEvent event) {
        String reviewUrl = resolveReviewUrl(event, null);
        String subject = "[ProtectYou Claims] Repair Work Order — Claim " + event.claimId()
                + " (" + safe(event.partnerRepairCompany()) + ")";
        String body = """
                Hello %s (%s),

                Finance has approved the following ProtectYou Insurance claim for repair execution.

                Customer Contact:
                - Name: %s
                - Email: %s
                - Phone: %s

                %s
                %s
                Claim Workbench Reference: %s
                """.formatted(
                fallback(event.repairContactName(), "Repair Coordinator"),
                safe(event.partnerRepairCompany()),
                safe(event.claimantName()),
                safe(event.claimantEmail()),
                safe(event.claimantContactNumber()),
                buildClaimSummaryBlock(event),
                buildDocumentSection(event.documents()),
                reviewUrl
        ).stripTrailing() + "\n";

        return new ComposedEmail(event.type(), trimToEmpty(event.repairContactEmail()), List.of(), subject, body);
    }

    private ComposedEmail composeCustomerRepairInProgress(ClaimNotificationEvent event) {
        String reviewUrl = resolveReviewUrl(event, null);
        List<String> cc = hasText(event.claimAdjusterEmail())
                ? List.of(event.claimAdjusterEmail().trim())
                : List.of();
        String subject = "[ProtectYou Insurance] Repair Partner Assigned — Claim " + event.claimId();
        String body = """
                Dear %s,

                Good news — your claim %s has cleared Director and Finance approvals and is now assigned to our repair partner.

                Assigned Repair Partner Details:
                - Company: %s
                - Contact Name: %s
                - Contact Phone: %s
                - Contact Email: %s
                - Full Address: %s

                Your Claim Adjuster (%s — %s) is copied on this message for coordination.

                Track your claim progress at: %s
                """.formatted(
                fallback(event.claimantName(), "Customer"),
                event.claimId(),
                safe(event.partnerRepairCompany()),
                safe(event.repairContactName()),
                safe(event.repairContactNumber()),
                safe(event.repairContactEmail()),
                safe(event.repairCompanyFullAddress()),
                safe(event.claimAdjusterName()),
                safe(event.claimAdjusterEmail()),
                reviewUrl
        ).stripTrailing() + "\n";

        return new ComposedEmail(event.type(), trimToEmpty(event.claimantEmail()), cc, subject, body);
    }

    private ComposedEmail composeCustomerCompleted(ClaimNotificationEvent event) {
        String reviewUrl = resolveReviewUrl(event, null);
        String subject = "[ProtectYou Insurance] Claim Complete — Claim " + event.claimId();
        String noteSection = hasText(event.actionComment())
                ? "\nCompletion Note: " + event.actionComment().trim() + "\n"
                : "";
        String body = """
                Dear %s,

                Your insurance claim %s is now complete (Status: Customer Claim Successful).
                %s
                Summary:
                - Insurance Plan: %s (%s)
                - Repair Partner: %s
                - Settlement Type: %s
                - Estimated Repair Cost: %s

                Thank you for insuring with ProtectYou Insurance. View summary at: %s
                """.formatted(
                fallback(event.claimantName(), "Customer"),
                event.claimId(),
                noteSection,
                safe(event.insuranceName()),
                safe(event.insuranceType()),
                safe(event.partnerRepairCompany()),
                safe(event.settlementType()),
                formatAmount(event.currencyCode(), event.estimatedTotalRepairCosts()),
                reviewUrl
        ).stripTrailing() + "\n";

        return new ComposedEmail(event.type(), trimToEmpty(event.claimantEmail()), List.of(), subject, body);
    }

    private SimpleMailMessage toSimpleMailMessage(ComposedEmail composed, String fromAddress) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(fromAddress);
        if (hasText(properties.mail().replyTo())) {
            message.setReplyTo(properties.mail().replyTo());
        }
        message.setTo(composed.to());
        if (!composed.cc().isEmpty()) {
            message.setCc(composed.cc().toArray(String[]::new));
        }
        message.setSubject(composed.subject());
        message.setText(composed.body());
        return message;
    }

    private MimeMessage toMimeMailMessage(
            ComposedEmail composed,
            String fromAddress,
            List<LoadedAttachment> attachments,
            boolean forceFromAddress
    ) {
        MimeMessage mimeMessage = mailSender != null
                ? mailSender.createMimeMessage()
                : new MimeMessage(Session.getInstance(new Properties()));
        try {
            MimeMessageHelper helper = new MimeMessageHelper(
                    mimeMessage,
                    !attachments.isEmpty(),
                    StandardCharsets.UTF_8.name()
            );
            if (forceFromAddress || !LOCAL_DEFAULT_FROM.equalsIgnoreCase(fromAddress)) {
                helper.setFrom(fromAddress);
            }
            if (hasText(properties.mail().replyTo())) {
                helper.setReplyTo(properties.mail().replyTo());
            }
            helper.setTo(composed.to());
            if (!composed.cc().isEmpty()) {
                helper.setCc(composed.cc().toArray(String[]::new));
            }
            helper.setSubject(composed.subject());
            helper.setText(composed.body(), false);

            for (LoadedAttachment attachment : attachments) {
                helper.addAttachment(
                        attachment.fileName(),
                        new ByteArrayResource(attachment.bytes()),
                        attachment.contentType()
                );
            }
            return mimeMessage;
        } catch (MessagingException ex) {
            throw new MailPreparationException("Failed to compose MIME email with attachments", ex);
        }
    }

    private List<LoadedAttachment> loadAttachments(ClaimNotificationEvent event) {
        if (attachmentLoader == null || event.documents() == null || event.documents().isEmpty()) {
            return List.of();
        }
        List<LoadedAttachment> loaded = new ArrayList<>();
        for (DocumentReference doc : event.documents()) {
            if (!hasText(doc.storageUri())) {
                continue;
            }
            String fileName = fallback(doc.fileName(), "claim-document.bin");
            String contentType = fallback(doc.contentType(), "application/octet-stream");
            try {
                byte[] bytes = attachmentLoader.loadBytes(doc.storageUri());
                if (bytes != null && bytes.length > 0) {
                    loaded.add(new LoadedAttachment(fileName, contentType, bytes));
                }
            } catch (ResourceNotFoundException missingEx) {
                log.warn("Document storage object not found while attaching {} ({}) for claim {}",
                        fileName, doc.storageUri(), event.claimId());
            } catch (ServiceUnavailableException transientEx) {
                throw new EmailDispatchTransientException(
                        event.claimId(),
                        event.type(),
                        EmailDispatchTransientException.FailureReason.ATTACHMENT_STORAGE_UNAVAILABLE,
                        "Supporting document storage temporarily unavailable for email attachment " + fileName,
                        transientEx
                );
            }
        }
        return loaded;
    }

    private String resolveFromAddress() {
        String configuredFrom = trimToEmpty(properties.mail().from());
        if ((configuredFrom.isEmpty() || LOCAL_DEFAULT_FROM.equalsIgnoreCase(configuredFrom))
                && smtpUsername.contains("@")) {
            return smtpUsername;
        }
        return configuredFrom.isEmpty() ? LOCAL_DEFAULT_FROM : configuredFrom;
    }

    private String resolvePublicReplyTo() {
        String configuredReplyTo = trimToEmpty(properties.mail().replyTo());
        if (configuredReplyTo.isEmpty() || configuredReplyTo.toLowerCase(java.util.Locale.ROOT).endsWith(".local")) {
            return null;
        }
        return configuredReplyTo;
    }

    private record LoadedAttachment(String fileName, String contentType, byte[] bytes) {
    }

    private String buildClaimSummaryBlock(ClaimNotificationEvent event) {
        return """
                Claim Summary:
                - Claim ID: %s
                - Status: %s
                - Market / Currency: %s (%s)
                - Claimant: %s (%s)
                - Insurance Plan: %s (%s)
                - Claiming Asset: %s
                - Incident Type: %s at %s
                - Settlement Type: %s
                - Estimated Repair Cost: %s
                - Total Insured Sum: %s
                - Adjuster: %s (%s)""".formatted(
                event.claimId(),
                safe(event.claimStatus()),
                safe(event.marketCode()),
                safe(event.currencyCode()),
                safe(event.claimantName()),
                safe(event.claimantEmail()),
                safe(event.insuranceName()),
                safe(event.insuranceType()),
                safe(event.claimingAsset()),
                safe(event.incidentType()),
                safe(event.incidentLocation()),
                safe(event.settlementType()),
                formatAmount(event.currencyCode(), event.estimatedTotalRepairCosts()),
                formatAmount(event.currencyCode(), event.totalInsuredSum()),
                safe(event.claimAdjusterName()),
                safe(event.claimAdjusterEmail())
        );
    }

    private String buildDocumentSection(List<DocumentReference> documents) {
        if (documents == null || documents.isEmpty()) {
            return "Supporting Documents: None attached yet.";
        }
        StringBuilder builder = new StringBuilder("Supporting Documents:\n");
        for (DocumentReference doc : documents) {
            builder.append("- ")
                    .append(safe(doc.fileName()))
                    .append(" (")
                    .append(safe(doc.contentType()))
                    .append(") | Storage: ")
                    .append(safe(doc.storageUri()));
            if (hasText(doc.consoleUrl())) {
                builder.append(" | Console: ").append(doc.consoleUrl().trim());
            }
            builder.append('\n');
        }
        return builder.toString().stripTrailing();
    }

    private String resolveReviewUrl(ClaimNotificationEvent event, String actionQuery) {
        if (hasText(event.reviewUrl())) {
            return event.reviewUrl().trim();
        }
        String base = properties.appBaseUrl() + "/claims/" + event.claimId();
        return hasText(actionQuery) ? base + "?action=" + actionQuery : base;
    }

    private static String formatAmount(String currencyCode, BigDecimal amount) {
        if (amount == null) {
            return "N/A";
        }
        return (hasText(currencyCode) ? currencyCode.trim() + " " : "") + amount.toPlainString();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static String safe(String value) {
        return hasText(value) ? value.trim() : "N/A";
    }

    private static String fallback(String value, String defaultValue) {
        return hasText(value) ? value.trim() : defaultValue;
    }
}
