package com.ceci.claimsworkbenchapi.claims.controller;

import com.ceci.claimsworkbenchapi.claims.dto.ClaimFormOptionsResponse;
import com.ceci.claimsworkbenchapi.claims.dto.MarketOptionDto;
import com.ceci.claimsworkbenchapi.claims.service.ClaimMetaService;
import com.ceci.claimsworkbenchapi.common.dto.ApiError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/meta")
@RequiredArgsConstructor
@Tag(name = "Reference Metadata", description = "Markets, currencies, and claim form dropdown options")
public class ClaimMetaController {

    private final ClaimMetaService claimMetaService;

    @GetMapping("/options")
    @Operation(
            summary = "List claim form and filter options",
            description = "Returns the 6 active markets with currencies and all allowed claim dropdown enum options."
    )
    @ApiResponse(responseCode = "200", description = "Metadata options retrieved successfully")
    public ClaimFormOptionsResponse getFormOptions() {
        return claimMetaService.getFormOptions();
    }

    @GetMapping("/markets/{code}")
    @Operation(
            summary = "Get active market by code",
            description = "Returns details and currency for a specific active market code (e.g., US, UK, EU, IN, SG, AU)."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Market found"),
            @ApiResponse(
                    responseCode = "404",
                    description = "Market not found",
                    content = @Content(schema = @Schema(implementation = ApiError.class))
            )
    })
    public MarketOptionDto getMarketByCode(@PathVariable String code) {
        return claimMetaService.getMarketByCode(code);
    }
}
