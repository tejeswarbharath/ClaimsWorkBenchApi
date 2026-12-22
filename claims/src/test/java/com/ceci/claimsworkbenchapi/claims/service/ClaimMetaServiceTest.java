package com.ceci.claimsworkbenchapi.claims.service;

import com.ceci.claimsworkbenchapi.claims.dto.ClaimFormOptionsResponse;
import com.ceci.claimsworkbenchapi.claims.dto.MarketOptionDto;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimingAsset;
import com.ceci.claimsworkbenchapi.claims.entity.IncidentType;
import com.ceci.claimsworkbenchapi.claims.entity.InspectionAuthority;
import com.ceci.claimsworkbenchapi.claims.entity.InsuranceTier;
import com.ceci.claimsworkbenchapi.claims.entity.MarketReference;
import com.ceci.claimsworkbenchapi.claims.entity.SettlementType;
import com.ceci.claimsworkbenchapi.claims.mapper.ClaimMetaMapper;
import com.ceci.claimsworkbenchapi.claims.repository.MarketReferenceRepository;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClaimMetaServiceTest {

    @Test
    void shouldReturnDatabaseMarketsAndAllFormEnums() {
        MarketReference us = market("US", "United States", "North America", "USD", true);
        MarketReference uk = market("UK", "United Kingdom", "Europe", "GBP", true);
        ClaimMetaService service = new ClaimMetaService(stubRepo(List.of(uk, us)), new ClaimMetaMapper());

        ClaimFormOptionsResponse options = service.getFormOptions();

        assertThat(options.markets()).extracting(MarketOptionDto::code).containsExactly("UK", "US");
        assertThat(options.insuranceTiers()).hasSize(InsuranceTier.values().length);
        assertThat(options.claimingAssets()).hasSize(ClaimingAsset.values().length);
        assertThat(options.incidentTypes()).hasSize(IncidentType.values().length);
        assertThat(options.inspectionAuthorities()).hasSize(InspectionAuthority.values().length);
        assertThat(options.settlementTypes()).hasSize(SettlementType.values().length);
        assertThat(options.claimStatuses()).hasSize(ClaimStatus.values().length);
    }

    @Test
    void shouldFallbackToSixEnumMarketsWhenLookupTableEmpty() {
        ClaimMetaService service = new ClaimMetaService(stubRepo(List.of()), new ClaimMetaMapper());

        ClaimFormOptionsResponse options = service.getFormOptions();

        assertThat(options.markets()).hasSize(6);
        assertThat(options.markets()).extracting(MarketOptionDto::currencyCode)
                .containsExactlyInAnyOrder("USD", "GBP", "EUR", "INR", "SGD", "AUD");
    }

    @Test
    void shouldNormalizeCodeWhenFetchingActiveMarket() {
        MarketReference india = market("IN", "India", "Asia Pacific", "INR", true);
        ClaimMetaService service = new ClaimMetaService(stubRepo(List.of(india)), new ClaimMetaMapper());

        MarketOptionDto result = service.getMarketByCode(" in ");

        assertThat(result.code()).isEqualTo("IN");
        assertThat(result.currencyCode()).isEqualTo("INR");
    }

    @Test
    void shouldThrowResourceNotFoundForUnknownOrInactiveMarket() {
        MarketReference inactive = market("ZZ", "Test", "Test", "ZZZ", false);
        ClaimMetaService service = new ClaimMetaService(stubRepo(List.of(inactive)), new ClaimMetaMapper());

        assertThatThrownBy(() -> service.getMarketByCode("ZZ"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.getMarketByCode("NOPE"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    private static MarketReferenceRepository stubRepo(List<MarketReference> rows) {
        return new MarketReferenceRepository() {
            @Override
            public List<MarketReference> findByActiveTrueOrderByCodeAsc() {
                return rows.stream().filter(MarketReference::isActive).toList();
            }

            @Override
            public Optional<MarketReference> findById(String code) {
                return rows.stream().filter(m -> m.getCode().equals(code)).findFirst();
            }
        };
    }

    private static MarketReference market(String code, String name, String region, String currency, boolean active) {
        return MarketReference.builder()
                .code(code)
                .name(name)
                .region(region)
                .currencyCode(currency)
                .active(active)
                .build();
    }
}
