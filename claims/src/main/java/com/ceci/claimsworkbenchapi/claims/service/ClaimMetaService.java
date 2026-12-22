package com.ceci.claimsworkbenchapi.claims.service;

import com.ceci.claimsworkbenchapi.claims.dto.ClaimFormOptionsResponse;
import com.ceci.claimsworkbenchapi.claims.dto.MarketOptionDto;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimingAsset;
import com.ceci.claimsworkbenchapi.claims.entity.IncidentType;
import com.ceci.claimsworkbenchapi.claims.entity.InspectionAuthority;
import com.ceci.claimsworkbenchapi.claims.entity.InsuranceTier;
import com.ceci.claimsworkbenchapi.claims.entity.Market;
import com.ceci.claimsworkbenchapi.claims.entity.MarketReference;
import com.ceci.claimsworkbenchapi.claims.entity.SettlementType;
import com.ceci.claimsworkbenchapi.claims.mapper.ClaimMetaMapper;
import com.ceci.claimsworkbenchapi.claims.repository.MarketReferenceRepository;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class ClaimMetaService {

    private final MarketReferenceRepository marketReferenceRepository;
    private final ClaimMetaMapper claimMetaMapper;

    @Transactional(readOnly = true)
    public ClaimFormOptionsResponse getFormOptions() {
        List<MarketReference> activeMarkets = marketReferenceRepository.findByActiveTrueOrderByCodeAsc();
        List<MarketOptionDto> marketOptions = activeMarkets.isEmpty()
                ? Arrays.stream(Market.values()).map(claimMetaMapper::toMarketOption).toList()
                : activeMarkets.stream().map(claimMetaMapper::toMarketOption).toList();

        return new ClaimFormOptionsResponse(
                marketOptions,
                claimMetaMapper.toEnumOptions(InsuranceTier.values(), InsuranceTier::getDisplayName),
                claimMetaMapper.toEnumOptions(ClaimingAsset.values(), ClaimingAsset::getDisplayName),
                claimMetaMapper.toEnumOptions(IncidentType.values(), IncidentType::getDisplayName),
                claimMetaMapper.toEnumOptions(InspectionAuthority.values(), InspectionAuthority::getDisplayName),
                claimMetaMapper.toEnumOptions(SettlementType.values(), SettlementType::getDisplayName),
                claimMetaMapper.toEnumOptions(ClaimStatus.values(), ClaimStatus::getDisplayName)
        );
    }

    @Transactional(readOnly = true)
    public MarketOptionDto getMarketByCode(String code) {
        String normalizedCode = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        return marketReferenceRepository.findById(normalizedCode)
                .filter(MarketReference::isActive)
                .map(claimMetaMapper::toMarketOption)
                .orElseThrow(() -> new ResourceNotFoundException("Active market not found: " + code));
    }
}
