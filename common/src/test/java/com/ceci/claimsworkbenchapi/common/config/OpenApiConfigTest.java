package com.ceci.claimsworkbenchapi.common.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OpenApiConfigTest {

    @Test
    void shouldConfigureOpenApiMetadataBearerSchemeAndErrorSchema() {
        OpenApiConfig config = new OpenApiConfig();

        OpenAPI openApi = config.claimsWorkbenchOpenApi();

        assertThat(openApi.getInfo().getTitle()).isEqualTo("ProtectYou Insurance - Claims Workbench API");
        assertThat(openApi.getInfo().getVersion()).isEqualTo("1.0.0");
        assertThat(openApi.getComponents().getSecuritySchemes())
                .containsKey(OpenApiConfig.BEARER_AUTH_SCHEME);
        assertThat(openApi.getComponents().getSecuritySchemes().get(OpenApiConfig.BEARER_AUTH_SCHEME).getType())
                .isEqualTo(SecurityScheme.Type.HTTP);
        assertThat(openApi.getComponents().getSchemas()).containsKey("ApiError");
    }
}
