package com.ceci.claimsworkbenchapi.workflow.controller;

import com.ceci.claimsworkbenchapi.common.dto.ApiError;
import com.ceci.claimsworkbenchapi.workflow.dto.ClaimEventResponse;
import com.ceci.claimsworkbenchapi.workflow.dto.ClaimWorkflowActionRequest;
import com.ceci.claimsworkbenchapi.workflow.dto.ClaimWorkflowActionResponse;
import com.ceci.claimsworkbenchapi.workflow.service.ClaimWorkflowService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/claims/{claimId}")
@RequiredArgsConstructor
@Tag(name = "Claim Workflow", description = "Owner-scoped claim review transitions and immutable audit timeline")
public class ClaimWorkflowController {

    private final ClaimWorkflowService claimWorkflowService;

    @PostMapping("/workflow/actions")
    @Operation(
            summary = "Execute a claim workflow action",
            description = "Transitions an owned claim between review stages, appends an immutable ClaimEvent, and emits workflow notifications."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Workflow transition applied"),
            @ApiResponse(
                    responseCode = "400",
                    description = "Invalid transition, missing rejection comment, or malformed If-Match header",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "Claim not found or owned by another user",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            ),
            @ApiResponse(
                    responseCode = "409",
                    description = "Optimistic lock version mismatch",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            )
    })
    public ResponseEntity<ClaimWorkflowActionResponse> executeWorkflowAction(
            @PathVariable UUID claimId,
            @Parameter(in = ParameterIn.HEADER, name = HttpHeaders.IF_MATCH, description = "Optional claim ETag/version")
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody ClaimWorkflowActionRequest request
    ) {
        ClaimWorkflowActionResponse response = claimWorkflowService.executeAction(claimId, request, ifMatch);
        return ResponseEntity.ok()
                .eTag("\"" + response.claim().version() + "\"")
                .body(response);
    }

    @GetMapping("/events")
    @Operation(
            summary = "List immutable claim audit events",
            description = "Returns chronological workflow audit history for an owned claim."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Audit timeline retrieved"),
            @ApiResponse(
                    responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "Claim not found or owned by another user",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            )
    })
    public ResponseEntity<List<ClaimEventResponse>> listClaimEvents(@PathVariable UUID claimId) {
        return ResponseEntity.ok(claimWorkflowService.listClaimEvents(claimId));
    }
}
