package com.ceci.claimsworkbenchapi.claims.controller;

import com.ceci.claimsworkbenchapi.claims.dto.ClaimFormOptionsResponse;
import com.ceci.claimsworkbenchapi.claims.dto.MarketOptionDto;
import com.ceci.claimsworkbenchapi.claims.dto.OptionItemDto;
import com.ceci.claimsworkbenchapi.claims.service.ClaimMetaService;
import com.ceci.claimsworkbenchapi.common.exception.GlobalExceptionHandler;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.hamcrest.Matchers.is;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class ClaimMetaControllerTest {

    @Mock
    private ClaimMetaService claimMetaService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new ClaimMetaController(claimMetaService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldReturnFormOptions() throws Exception {
        ClaimFormOptionsResponse response = new ClaimFormOptionsResponse(
                List.of(new MarketOptionDto("US", "United States", "North America", "USD")),
                List.of(new OptionItemDto("GOLD_TIER", "Gold Tier")),
                List.of(new OptionItemDto("CARS", "Cars")),
                List.of(new OptionItemDto("ROAD_ACCIDENT", "Road Accident")),
                List.of(new OptionItemDto("POLICE", "Police")),
                List.of(new OptionItemDto("CASHLESS_GARAGE_REPAIR", "Cashless Garage Repair")),
                List.of(new OptionItemDto("SUBMITTED", "Submitted"))
        );
        when(claimMetaService.getFormOptions()).thenReturn(response);

        mockMvc.perform(get("/api/meta/options"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markets[0].code", is("US")))
                .andExpect(jsonPath("$.insuranceTiers[0].displayName", is("Gold Tier")))
                .andExpect(jsonPath("$.claimStatuses[0].code", is("SUBMITTED")));
    }

    @Test
    void shouldReturnStandard404ApiErrorWhenMarketMissing() throws Exception {
        when(claimMetaService.getMarketByCode("XX"))
                .thenThrow(new ResourceNotFoundException("Active market not found: XX"));

        mockMvc.perform(get("/api/meta/markets/XX"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status", is(404)))
                .andExpect(jsonPath("$.code", is("RESOURCE_NOT_FOUND")))
                .andExpect(jsonPath("$.message", is("Active market not found: XX")))
                .andExpect(jsonPath("$.path", is("/api/meta/markets/XX")));
    }
}
