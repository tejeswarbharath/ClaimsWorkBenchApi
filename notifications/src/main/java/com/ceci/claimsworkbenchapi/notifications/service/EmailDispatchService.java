package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.config.NotificationProperties;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent.DocumentReference;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

@Slf4j
@Service
public class EmailDispatchService {

    private final NotificationProperties properties;
    private final JavaMailSender mailSender;

    @Autowired
    public EmailDispatchService(
            NotificationProperties properties,
            ObjectProvider<JavaMailSender> mailSenderProvider
    ) {
        this(properties, mailSenderProvider.getIfAvailable());
    }

    public EmailDispatchService(NotificationProperties properties, JavaMailSender mailSender) {
        this.properties = Objects.requireNonNull(properties, "NotificationProperties must not be null");
        this.mailSender = mailSender;
    }

    public ComposedEmail dispatch(ClaimNotificationEvent event) {
        ComposedEmail composed = composeEmail(event);
        if (composed.to() == null || composed.to().isBlank()) {
            throw new IllegalStateException("Recipient email is missing for notification " + event.type()
                    + " on claim " + event.claimId());
        }

        if (properties.mail().enabled()) {
            if (mailSender == null) {
                throw new IllegalStateException("Mail dispatch is enabled, but no JavaMailSender bean is configured");
            }
            SimpleMailMessage message = toSimpleMailMessage(composed);
            mailSender.send(message);
            log.info("Dispatched {} email for claim {} to={} cc={}",
                    composed.type(), event.claimId(), composed.to(), composed.cc());
        } else {
            log.info("[Mail Dry-Run] type={} claimId={} to={} cc={} subject=\"{}\"",
                    composed.type(), event.claimId(), composed.to(), composed.cc(), composed.subject());
        }

        return composed;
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

    private SimpleMailMessage toSimpleMailMessage(ComposedEmail composed) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(properties.mail().from());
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
