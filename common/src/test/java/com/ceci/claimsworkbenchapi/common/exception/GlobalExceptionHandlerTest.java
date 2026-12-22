package com.ceci.claimsworkbenchapi.common.exception;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GlobalExceptionHandlerTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new TestController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void shouldReturn400WithSortedFieldErrorsOnBeanValidationFailure() throws Exception {
        mockMvc.perform(post("/test/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "",
                                  "email": "not-an-email",
                                  "amount": -5
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.code", is("VALIDATION_ERROR")))
                .andExpect(jsonPath("$.path", is("/test/validate")))
                .andExpect(jsonPath("$.fieldErrors", hasSize(3)))
                .andExpect(jsonPath("$.fieldErrors[0].field", is("amount")))
                .andExpect(jsonPath("$.fieldErrors[1].field", is("email")))
                .andExpect(jsonPath("$.fieldErrors[2].field", is("name")));
    }

    @Test
    void shouldReturn400OnMalformedJson() throws Exception {
        mockMvc.perform(post("/test/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.code", is("MALFORMED_REQUEST")));
    }

    @Test
    void shouldReturn404OnResourceNotFoundException() throws Exception {
        mockMvc.perform(get("/test/not-found"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status", is(404)))
                .andExpect(jsonPath("$.code", is("RESOURCE_NOT_FOUND")))
                .andExpect(jsonPath("$.message", is("Claim not found")))
                .andExpect(jsonPath("$.path", is("/test/not-found")));
    }

    @Test
    void shouldReturn409OnConflictException() throws Exception {
        mockMvc.perform(get("/test/conflict"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status", is(409)))
                .andExpect(jsonPath("$.code", is("CONFLICT")))
                .andExpect(jsonPath("$.message", is("Stale claim version")));
    }

    @Test
    void shouldReturn412OnPreconditionFailedException() throws Exception {
        mockMvc.perform(get("/test/precondition-failed"))
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.status", is(412)))
                .andExpect(jsonPath("$.code", is("PRECONDITION_FAILED")))
                .andExpect(jsonPath("$.message", is("If-Match precondition failed")));
    }

    @Test
    void shouldReturn403OnForbiddenOperationException() throws Exception {
        mockMvc.perform(get("/test/forbidden"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)))
                .andExpect(jsonPath("$.code", is("FORBIDDEN")));
    }

    @Test
    void shouldReturn500WithoutLeakingInternalDetailsOnUnexpectedException() throws Exception {
        mockMvc.perform(get("/test/unexpected"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status", is(500)))
                .andExpect(jsonPath("$.code", is("INTERNAL_ERROR")))
                .andExpect(jsonPath("$.message", is("An unexpected error occurred")))
                .andExpect(jsonPath("$.message", not(containsString("secret-db-detail"))));
    }

    @RestController
    @RequestMapping("/test")
    static class TestController {

        @PostMapping("/validate")
        String validate(@Valid @RequestBody SampleRequest request) {
            return "ok";
        }

        @GetMapping("/not-found")
        String notFound() {
            throw new ResourceNotFoundException("Claim not found");
        }

        @GetMapping("/conflict")
        String conflict() {
            throw new ConflictException("Stale claim version");
        }

        @GetMapping("/precondition-failed")
        String preconditionFailed() {
            throw new PreconditionFailedException("If-Match precondition failed");
        }

        @GetMapping("/forbidden")
        String forbidden() {
            throw new ForbiddenOperationException("Contributor cannot edit non-submitted claim");
        }

        @GetMapping("/unexpected")
        String unexpected() {
            throw new IllegalStateException("secret-db-detail");
        }
    }

    record SampleRequest(
            @NotBlank String name,
            @Email String email,
            @Min(0) int amount
    ) {
    }
}
