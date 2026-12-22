package com.ceci.claimsworkbenchapi.claims.controller;

import com.ceci.claimsworkbenchapi.claims.dto.ClaimDetailResponse;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimSummaryItemDto;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimUpsertRequest;
import com.ceci.claimsworkbenchapi.claims.dto.DashboardSummaryResponse;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimingAsset;
import com.ceci.claimsworkbenchapi.claims.entity.Market;
import com.ceci.claimsworkbenchapi.claims.service.ClaimService;
import com.ceci.claimsworkbenchapi.common.dto.ApiError;
import com.ceci.claimsworkbenchapi.common.dto.PagedResponse;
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
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/claims")
@RequiredArgsConstructor
@Tag(name = "Claims", description = "Owner-scoped claims CRUD, search, optimistic locking, and summary metrics")
public class ClaimController {

    private final ClaimService claimService;

    @PostMapping
    @Operation(
            summary = "Create a new claim",
            description = "Creates an owner-scoped claim in SUBMITTED status and emits the initial audit event."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Claim created"),
            @ApiResponse(
                    responseCode = "400",
                    description = "Validation or market/currency error",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            )
    })
    public ResponseEntity<ClaimDetailResponse> createClaim(@Valid @RequestBody ClaimUpsertRequest request) {
        ClaimDetailResponse created = claimService.createClaim(request);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.id())
                .toUri();
        return ResponseEntity.created(location)
                .eTag(formatETag(created.version()))
                .body(created);
    }

    @GetMapping
    @Operation(
            summary = "List claims for the current user",
            description = "Supports full-text search, status/market/asset/adjuster filters, pagination, and whitelisted sorting."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Claims page retrieved"),
            @ApiResponse(
                    responseCode = "400",
                    description = "Invalid filter, pagination, or sort field",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            )
    })
    public PagedResponse<ClaimSummaryItemDto> listClaims(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) ClaimStatus status,
            @RequestParam(required = false) Market market,
            @RequestParam(required = false) ClaimingAsset asset,
            @RequestParam(required = false) String adjuster,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC)
            @ParameterObject Pageable pageable
    ) {
        return claimService.listClaims(search, status, market, asset, adjuster, pageable);
    }

    @GetMapping("/summary")
    @Operation(
            summary = "Get dashboard summary metrics",
            description = "Computes status counts and open liability exposure grouped by market and currency for the current user."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Summary retrieved"),
            @ApiResponse(
                    responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            )
    })
    public DashboardSummaryResponse getDashboardSummary() {
        return claimService.getDashboardSummary();
    }

    @GetMapping("/{id}")
    @Operation(
            summary = "Get claim details by ID",
            description = "Returns an owner-scoped claim detail payload with an ETag header for optimistic locking."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Claim retrieved"),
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
    public ResponseEntity<ClaimDetailResponse> getClaim(@PathVariable UUID id) {
        ClaimDetailResponse detail = claimService.getClaim(id);
        return ResponseEntity.ok()
                .eTag(formatETag(detail.version()))
                .body(detail);
    }

    @PutMapping("/{id}")
    @Operation(
            summary = "Update an existing claim",
            description = "Updates claim details enforcing owner scoping, role/status edit rules, and ETag/version optimistic locking."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Claim updated"),
            @ApiResponse(
                    responseCode = "400",
                    description = "Validation error, malformed If-Match, or invalid currency",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "Contributor cannot edit claim outside SUBMITTED status",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "Claim not found or owned by another user",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            ),
            @ApiResponse(
                    responseCode = "409",
                    description = "Optimistic locking version conflict",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            )
    })
    public ResponseEntity<ClaimDetailResponse> updateClaim(
            @PathVariable UUID id,
            @Parameter(
                    in = ParameterIn.HEADER,
                    name = HttpHeaders.IF_MATCH,
                    description = "Expected claim ETag version, e.g. \"0\""
            )
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody ClaimUpsertRequest request
    ) {
        ClaimDetailResponse updated = claimService.updateClaim(id, request, ifMatch);
        return ResponseEntity.ok()
                .eTag(formatETag(updated.version()))
                .body(updated);
    }

    private static String formatETag(Long version) {
        return "\"" + (version == null ? 0L : version) + "\"";
    }
}
