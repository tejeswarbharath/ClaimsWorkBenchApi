package com.ceci.claimsworkbenchapi;

import com.ceci.claimsworkbenchapi.claims.controller.ClaimMetaController;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimFormOptionsResponse;
import com.ceci.claimsworkbenchapi.claims.dto.MarketOptionDto;
import com.ceci.claimsworkbenchapi.claims.service.ClaimMetaService;
import com.ceci.claimsworkbenchapi.common.exception.GlobalExceptionHandler;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.hamcrest.Matchers.is;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ClaimMetaController.class)
@Import(GlobalExceptionHandler.class)
class ClaimMetaWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ClaimMetaService claimMetaService;

    @Test
    void shouldExposeMetaOptionsAndConsistent404ErrorThroughSpringBootWebMvc() throws Exception {
        when(claimMetaService.getFormOptions()).thenReturn(new ClaimFormOptionsResponse(
                List.of(new MarketOptionDto("UK", "United Kingdom", "Europe", "GBP")),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of()
        ));
        when(claimMetaService.getMarketByCode("UNKNOWN"))
                .thenThrow(new ResourceNotFoundException("Active market not found: UNKNOWN"));

        mockMvc.perform(get("/api/meta/options"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markets[0].currencyCode", is("GBP")));

        mockMvc.perform(get("/api/meta/markets/UNKNOWN"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is("RESOURCE_NOT_FOUND")))
                .andExpect(jsonPath("$.status", is(404)));
    }
}
