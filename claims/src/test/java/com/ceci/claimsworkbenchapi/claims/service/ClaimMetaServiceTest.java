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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClaimMetaServiceTest {

    @Mock
    private MarketReferenceRepository marketReferenceRepository;

    private ClaimMetaService claimMetaService;

    @BeforeEach
    void setUp() {
        claimMetaService = new ClaimMetaService(marketReferenceRepository, new ClaimMetaMapper());
    }

    @Test
    void shouldReturnDatabaseMarketsAndAllFormEnums() {
        MarketReference us = MarketReference.builder()
                .code("US")
                .name("United States")
                .region("North America")
                .currencyCode("USD")
                .active(true)
                .build();
        MarketReference uk = MarketReference.builder()
                .code("UK")
                .name("United Kingdom")
                .region("Europe")
                .currencyCode("GBP")
                .active(true)
                .build();

        when(marketReferenceRepository.findByActiveTrueOrderByCodeAsc()).thenReturn(List.of(uk, us));

        ClaimFormOptionsResponse options = claimMetaService.getFormOptions();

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
        when(marketReferenceRepository.findByActiveTrueOrderByCodeAsc()).thenReturn(List.of());

        ClaimFormOptionsResponse options = claimMetaService.getFormOptions();

        assertThat(options.markets()).hasSize(6);
        assertThat(options.markets()).extracting(MarketOptionDto::currencyCode)
                .containsExactlyInAnyOrder("USD", "GBP", "EUR", "INR", "SGD", "AUD");
    }

    @Test
    void shouldNormalizeCodeWhenFetchingActiveMarket() {
        MarketReference india = MarketReference.builder()
                .code("IN")
                .name("India")
                .region("Asia Pacific")
                .currencyCode("INR")
                .active(true)
                .build();

        when(marketReferenceRepository.findById("IN")).thenReturn(Optional.of(india));

        MarketOptionDto result = claimMetaService.getMarketByCode(" in ");

        assertThat(result.code()).isEqualTo("IN");
        assertThat(result.currencyCode()).isEqualTo("INR");
    }

    @Test
    void shouldThrowResourceNotFoundForUnknownOrInactiveMarket() {
        MarketReference inactive = MarketReference.builder()
                .code("ZZ")
                .name("Test")
                .region("Test")
                .currencyCode("ZZZ")
                .active(false)
                .build();
        when(marketReferenceRepository.findById("ZZ")).thenReturn(Optional.of(inactive));
        when(marketReferenceRepository.findById("NOPE")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> claimMetaService.getMarketByCode("ZZ"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> claimMetaService.getMarketByCode("NOPE"))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
