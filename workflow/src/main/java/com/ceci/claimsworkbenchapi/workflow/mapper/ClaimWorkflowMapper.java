package com.ceci.claimsworkbenchapi.workflow.mapper;

import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.entity.Claimant;
import com.ceci.claimsworkbenchapi.claims.entity.Policy;
import com.ceci.claimsworkbenchapi.documents.entity.ClaimDocument;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent.DocumentReference;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationType;
import com.ceci.claimsworkbenchapi.workflow.dto.ClaimEventResponse;
import com.ceci.claimsworkbenchapi.workflow.dto.WorkflowActionType;
import com.ceci.claimsworkbenchapi.workflow.entity.ClaimEvent;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
public class ClaimWorkflowMapper {

    public ClaimEventResponse toEventResponse(ClaimEvent event) {
        ClaimStatus fromStatus = event.getFromStatus();
        ClaimStatus toStatus = event.getToStatus();

        return new ClaimEventResponse(
                event.getId(),
                event.getClaim() != null ? event.getClaim().getId() : null,
                fromStatus,
                fromStatus != null ? fromStatus.getDisplayName() : null,
                toStatus,
                toStatus != null ? toStatus.getDisplayName() : null,
                event.getActorUser() != null ? event.getActorUser().getId() : null,
                event.getActorUser() != null ? event.getActorUser().getName() : null,
                event.getWorkflowRoleActed(),
                event.getAction(),
                event.getComment(),
                event.getCreatedAt()
        );
    }

    public List<ClaimEventResponse> toEventList(List<ClaimEvent> events) {
        return events.stream()
                .map(this::toEventResponse)
                .toList();
    }

    public List<ClaimNotificationEvent> toNotificationEvents(
            WorkflowActionType action,
            Claim claim,
            String actorName,
            String comment,
            List<ClaimDocument> documents
    ) {
        List<DocumentReference> documentRefs = toDocumentReferences(documents);
        return switch (action) {
            case SUBMIT_TO_DIRECTOR -> List.of(
                    buildNotificationEvent(ClaimNotificationType.DIRECTOR_REVIEW_REQUESTED, claim, actorName, comment, documentRefs)
            );
            case DIRECTOR_APPROVE -> List.of(
                    buildNotificationEvent(ClaimNotificationType.FINANCE_REVIEW_REQUESTED, claim, actorName, comment, documentRefs)
            );
            case DIRECTOR_REJECT, FINANCE_REJECT -> List.of(
                    buildNotificationEvent(ClaimNotificationType.CUSTOMER_CLAIM_DENIED, claim, actorName, comment, documentRefs)
            );
            case FINANCE_APPROVE -> List.of(
                    buildNotificationEvent(ClaimNotificationType.PARTNER_REPAIR_DISPATCHED, claim, actorName, comment, documentRefs),
                    buildNotificationEvent(ClaimNotificationType.CUSTOMER_REPAIR_IN_PROGRESS, claim, actorName, comment, documentRefs)
            );
            case MARK_COMPLETE -> List.of(
                    buildNotificationEvent(ClaimNotificationType.CUSTOMER_CLAIM_COMPLETED, claim, actorName, comment, documentRefs)
            );
        };
    }

    private ClaimNotificationEvent buildNotificationEvent(
            ClaimNotificationType type,
            Claim claim,
            String actorName,
            String comment,
            List<DocumentReference> documents
    ) {
        Claimant claimant = claim.getClaimant();
        Policy policy = claim.getPolicy();

        return ClaimNotificationEvent.builder()
                .eventId(UUID.randomUUID())
                .type(type)
                .claimId(claim.getId())
                .claimStatus(claim.getStatus() != null ? claim.getStatus().getDisplayName() : null)
                .marketCode(policy != null && policy.getMarket() != null ? policy.getMarket().name() : null)
                .currencyCode(policy != null ? policy.getCurrency() : null)
                .claimantName(claimant != null ? claimant.getName() : null)
                .claimantEmail(claimant != null ? claimant.getEmail() : null)
                .claimantContactNumber(claimant != null ? claimant.getContactNumber() : null)
                .insuranceName(policy != null ? policy.getInsuranceName() : null)
                .insuranceType(policy != null && policy.getInsuranceType() != null
                        ? policy.getInsuranceType().getDisplayName()
                        : null)
                .claimingAsset(claim.getClaimingAsset() != null ? claim.getClaimingAsset().getDisplayName() : null)
                .incidentType(claim.getIncidentType() != null ? claim.getIncidentType().getDisplayName() : null)
                .incidentLocation(claim.getIncidentLocation())
                .settlementType(claim.getSettlementType() != null ? claim.getSettlementType().getDisplayName() : null)
                .estimatedTotalRepairCosts(claim.getEstimatedTotalRepairCosts())
                .totalInsuredSum(claim.getTotalInsuredSum())
                .directorName(claim.getDirectorName())
                .directorEmail(claim.getDirectorEmail())
                .claimAdjusterName(claim.getClaimAdjusterName())
                .claimAdjusterEmail(claim.getClaimAdjusterEmail())
                .partnerRepairCompany(claim.getPartnerRepairCompany())
                .repairContactName(claim.getRepairContactName())
                .repairContactNumber(claim.getRepairContactNumber())
                .repairContactEmail(claim.getRepairContactEmail())
                .repairCompanyFullAddress(claim.getRepairCompanyFullAddress())
                .denialReason(claim.getDenialReason())
                .actionComment(comment)
                .actorName(actorName)
                .documents(documents)
                .occurredAt(Instant.now())
                .build();
    }

    private List<DocumentReference> toDocumentReferences(List<ClaimDocument> documents) {
        if (documents == null || documents.isEmpty()) {
            return List.of();
        }
        return documents.stream()
                .map(doc -> DocumentReference.builder()
                        .documentId(doc.getId())
                        .fileName(doc.getFileName())
                        .contentType(doc.getContentType())
                        .sizeBytes(doc.getSizeBytes())
                        .storageUri(doc.getStorageUri())
                        .consoleUrl(doc.getConsoleUrl())
                        .build())
                .toList();
    }
}
