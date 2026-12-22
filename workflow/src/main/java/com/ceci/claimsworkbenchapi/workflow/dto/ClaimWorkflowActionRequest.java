package com.ceci.claimsworkbenchapi.workflow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "Request payload to execute an in-app claim review workflow transition")
public record ClaimWorkflowActionRequest(
        @NotNull(message = "Workflow action is required")
        WorkflowActionType action,

        @Size(max = 2000, message = "Comment must not exceed 2000 characters")
        String comment,

        @Schema(description = "Optional optimistic lock version matching ETag")
        Long version
) {
}
