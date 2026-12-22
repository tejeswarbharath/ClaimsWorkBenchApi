package com.ceci.claimsworkbenchapi;

import com.ceci.claimsworkbenchapi.auth.config.SecurityConfig;
import com.ceci.claimsworkbenchapi.auth.service.JwtService;
import com.ceci.claimsworkbenchapi.claims.controller.ClaimMetaController;
import com.ceci.claimsworkbenchapi.claims.entity.MarketReference;
import com.ceci.claimsworkbenchapi.claims.mapper.ClaimMetaMapper;
import com.ceci.claimsworkbenchapi.claims.repository.MarketReferenceRepository;
import com.ceci.claimsworkbenchapi.claims.service.ClaimMetaService;
import com.ceci.claimsworkbenchapi.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.support.DependencyInjectionTestExecutionListener;
import org.springframework.test.context.support.DirtiesContextTestExecutionListener;
import org.springframework.test.context.web.ServletTestExecutionListener;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ClaimMetaController.class)
@ActiveProfiles("test")
@Import({
        SecurityConfig.class,
        GlobalExceptionHandler.class,
        ClaimMetaService.class,
        ClaimMetaMapper.class,
        JwtService.class,
        ClaimMetaWebMvcTest.StubConfig.class
})
@TestExecutionListeners(
        listeners = {
                ServletTestExecutionListener.class,
                DependencyInjectionTestExecutionListener.class,
                DirtiesContextTestExecutionListener.class
        },
        mergeMode = TestExecutionListeners.MergeMode.REPLACE_DEFAULTS
)
class ClaimMetaWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void shouldPermitGetMetaEndpointsAndExposeConsistent404ErrorThroughSecurityChain() throws Exception {
        mockMvc.perform(get("/api/meta/options"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markets[0].currencyCode", is("GBP")));

        mockMvc.perform(get("/api/meta/markets/UK"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code", is("UK")))
                .andExpect(jsonPath("$.currencyCode", is("GBP")));

        mockMvc.perform(get("/api/meta/markets/UNKNOWN"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is("RESOURCE_NOT_FOUND")))
                .andExpect(jsonPath("$.status", is(404)))
                .andExpect(jsonPath("$.path", is("/api/meta/markets/UNKNOWN")));
    }

    @Test
    void shouldRejectNonGetMetaRequestsWithoutAuthenticationWith401ApiError() throws Exception {
        mockMvc.perform(post("/api/meta/options"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")))
                .andExpect(jsonPath("$.path", is("/api/meta/options")));
    }

    @TestConfiguration
    static class StubConfig {
        @Bean
        MarketReferenceRepository marketReferenceRepository() {
            MarketReference uk = MarketReference.builder()
                    .code("UK")
                    .name("United Kingdom")
                    .region("Europe")
                    .currencyCode("GBP")
                    .active(true)
                    .build();
            return new MarketReferenceRepository() {
                @Override
                public List<MarketReference> findByActiveTrueOrderByCodeAsc() {
                    return List.of(uk);
                }

                @Override
                public Optional<MarketReference> findById(String code) {
                    return "UK".equals(code) ? Optional.of(uk) : Optional.empty();
                }
            };
        }
    }
}
