package com.ceci.claimsworkbenchapi.workflow.dto;

import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.workflow.entity.WorkflowRole;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

@Schema(description = "Immutable claim workflow audit event")
public record ClaimEventResponse(
        UUID id,
        UUID claimId,
        ClaimStatus fromStatus,
        String fromStatusDisplayName,
        ClaimStatus toStatus,
        String toStatusDisplayName,
        UUID actorUserId,
        String actorName,
        WorkflowRole workflowRoleActed,
        String action,
        String comment,
        Instant createdAt
) {
}
