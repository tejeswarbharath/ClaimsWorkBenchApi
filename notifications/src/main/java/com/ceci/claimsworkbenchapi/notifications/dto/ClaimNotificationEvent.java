package com.ceci.claimsworkbenchapi.notifications.dto;

import lombok.Builder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Builder(toBuilder = true)
public record ClaimNotificationEvent(
        UUID eventId,
        ClaimNotificationType type,
        UUID claimId,
        String claimStatus,
        String marketCode,
        String currencyCode,
        String claimantName,
        String claimantEmail,
        String claimantContactNumber,
        String insuranceName,
        String insuranceType,
        String claimingAsset,
        String incidentType,
        String incidentLocation,
        String settlementType,
        BigDecimal estimatedTotalRepairCosts,
        BigDecimal totalInsuredSum,
        String directorName,
        String directorEmail,
        String claimAdjusterName,
        String claimAdjusterEmail,
        String partnerRepairCompany,
        String repairContactName,
        String repairContactNumber,
        String repairContactEmail,
        String repairCompanyFullAddress,
        String denialReason,
        String actionComment,
        String actorName,
        String reviewUrl,
        List<DocumentReference> documents,
        Instant occurredAt
) {

    public ClaimNotificationEvent {
        documents = documents == null ? List.of() : List.copyOf(documents);
    }

    public ClaimNotificationEvent normalized() {
        return toBuilder()
                .eventId(eventId == null ? UUID.randomUUID() : eventId)
                .occurredAt(occurredAt == null ? Instant.now() : occurredAt)
                .build();
    }

    @Builder
    public record DocumentReference(
            UUID documentId,
            String fileName,
            String contentType,
            Long sizeBytes,
            String storageUri,
            String consoleUrl
    ) {
    }
}
