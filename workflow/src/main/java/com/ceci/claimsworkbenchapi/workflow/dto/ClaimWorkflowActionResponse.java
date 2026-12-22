package com.ceci.claimsworkbenchapi.workflow.dto;

import com.ceci.claimsworkbenchapi.claims.dto.ClaimDetailResponse;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "Result of executing a claim workflow transition")
public record ClaimWorkflowActionResponse(
        ClaimDetailResponse claim,
        ClaimEventResponse event,
        List<WorkflowActionType> availableActions
) {
    public ClaimWorkflowActionResponse {
        availableActions = availableActions == null ? List.of() : List.copyOf(availableActions);
    }
}
