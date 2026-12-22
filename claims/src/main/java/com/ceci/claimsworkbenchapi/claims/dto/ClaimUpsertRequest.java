package com.ceci.claimsworkbenchapi.claims.dto;

import com.ceci.claimsworkbenchapi.claims.entity.ClaimingAsset;
import com.ceci.claimsworkbenchapi.claims.entity.IncidentType;
import com.ceci.claimsworkbenchapi.claims.entity.InspectionAuthority;
import com.ceci.claimsworkbenchapi.claims.entity.InsuranceTier;
import com.ceci.claimsworkbenchapi.claims.entity.Market;
import com.ceci.claimsworkbenchapi.claims.entity.SettlementType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

@Schema(description = "Claim intake and update payload containing all 25 claim form detail fields plus policy market")
public record ClaimUpsertRequest(
        @NotBlank @Size(max = 150) String name,
        @NotBlank @Email @Size(max = 255) String email,
        @NotBlank @Size(max = 40) String contactNumber,
        @NotBlank @Size(max = 255) String addressLine1,
        @Size(max = 255) String addressLine2,
        @NotBlank @Size(max = 120) String city,
        @NotBlank @Size(max = 30) String pinCode,

        @NotBlank @Size(max = 200) String insuranceName,
        @NotNull InsuranceTier insuranceType,
        @NotNull Market market,
        @Size(min = 3, max = 3) String currency,

        @NotNull ClaimingAsset claimingAsset,
        @NotNull IncidentType incidentType,
        @NotNull InspectionAuthority incidentInspectionAuthority,
        @NotBlank @Size(max = 500) String incidentLocation,
        @NotNull SettlementType settlementType,

        @NotBlank @Size(max = 150) String directorName,
        @NotBlank @Email @Size(max = 255) String directorEmail,
        @NotBlank @Size(max = 150) String claimAdjusterName,
        @NotBlank @Email @Size(max = 255) String claimAdjusterEmail,

        @NotNull @DecimalMin("0.00") BigDecimal estimatedTotalRepairCosts,
        @NotNull @DecimalMin("0.00") BigDecimal totalInsuredSum,

        @NotBlank @Size(max = 200) String partnerRepairCompany,
        @NotBlank @Size(max = 150) String repairContactName,
        @NotBlank @Size(max = 40) String repairContactNumber,
        @NotBlank @Email @Size(max = 255) String repairContactEmail,
        @NotBlank @Size(max = 500) String repairCompanyFullAddress,

        @Schema(description = "Optional optimistic locking version when updating without or alongside If-Match header")
        Long version
) {
}
