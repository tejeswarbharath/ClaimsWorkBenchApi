package com.ceci.claimsworkbenchapi.claims.controller;

import com.ceci.claimsworkbenchapi.claims.entity.MarketReference;
import com.ceci.claimsworkbenchapi.claims.mapper.ClaimMetaMapper;
import com.ceci.claimsworkbenchapi.claims.repository.MarketReferenceRepository;
import com.ceci.claimsworkbenchapi.claims.service.ClaimMetaService;
import com.ceci.claimsworkbenchapi.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ClaimMetaControllerTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        MarketReference us = MarketReference.builder()
                .code("US")
                .name("United States")
                .region("North America")
                .currencyCode("USD")
                .active(true)
                .build();

        MarketReferenceRepository stubRepo = new MarketReferenceRepository() {
            @Override
            public List<MarketReference> findByActiveTrueOrderByCodeAsc() {
                return List.of(us);
            }

            @Override
            public Optional<MarketReference> findById(String code) {
                return "US".equals(code) ? Optional.of(us) : Optional.empty();
            }
        };

        ClaimMetaService service = new ClaimMetaService(stubRepo, new ClaimMetaMapper());
        mockMvc = MockMvcBuilders.standaloneSetup(new ClaimMetaController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldReturnFormOptions() throws Exception {
        mockMvc.perform(get("/api/meta/options"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markets[0].code", is("US")))
                .andExpect(jsonPath("$.insuranceTiers[0].displayName", is("Gold Tier")))
                .andExpect(jsonPath("$.claimStatuses[0].code", is("SUBMITTED")));
    }

    @Test
    void shouldReturnStandard404ApiErrorWhenMarketMissing() throws Exception {
        mockMvc.perform(get("/api/meta/markets/XX"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status", is(404)))
                .andExpect(jsonPath("$.code", is("RESOURCE_NOT_FOUND")))
                .andExpect(jsonPath("$.message", is("Active market not found: XX")))
                .andExpect(jsonPath("$.path", is("/api/meta/markets/XX")));
    }
}
