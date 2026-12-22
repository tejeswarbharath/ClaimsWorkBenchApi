package com.ceci.claimsworkbenchapi.claims.mapper;

import com.ceci.claimsworkbenchapi.claims.dto.MarketOptionDto;
import com.ceci.claimsworkbenchapi.claims.dto.OptionItemDto;
import com.ceci.claimsworkbenchapi.claims.entity.Market;
import com.ceci.claimsworkbenchapi.claims.entity.MarketReference;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

@Component
public class ClaimMetaMapper {

    public MarketOptionDto toMarketOption(MarketReference market) {
        return new MarketOptionDto(
                market.getCode(),
                market.getName(),
                market.getRegion(),
                market.getCurrencyCode()
        );
    }

    public MarketOptionDto toMarketOption(Market market) {
        return new MarketOptionDto(
                market.name(),
                market.getDisplayName(),
                market.getRegion(),
                market.getCurrencyCode()
        );
    }

    public <E extends Enum<E>> List<OptionItemDto> toEnumOptions(
            E[] values,
            Function<E, String> labelExtractor
    ) {
        return Arrays.stream(values)
                .map(value -> new OptionItemDto(value.name(), labelExtractor.apply(value)))
                .toList();
    }
}
