package com.ceci.claimsworkbenchapi.common.config;

import com.ceci.claimsworkbenchapi.common.dto.ApiError;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

@Configuration
public class OpenApiConfig {

    public static final String BEARER_AUTH_SCHEME = "bearerAuth";

    @Bean
    public OpenAPI claimsWorkbenchOpenApi() {
        Components components = new Components()
                .addSecuritySchemes(
                        BEARER_AUTH_SCHEME,
                        new SecurityScheme()
                                .name(BEARER_AUTH_SCHEME)
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("JWT authentication token issued by /api/auth/login")
                );

        Map<String, Schema> errorSchemas = ModelConverters.getInstance().readAll(ApiError.class);
        errorSchemas.forEach(components::addSchemas);

        return new OpenAPI()
                .info(new Info()
                        .title("ProtectYou Insurance - Claims Workbench API")
                        .version("1.0.0")
                        .description("Modular monolith API for motor and property claims across 6 markets.")
                        .contact(new Contact().name("ProtectYou Insurance Engineering")))
                .components(components)
                .addSecurityItem(new SecurityRequirement().addList(BEARER_AUTH_SCHEME));
    }
}
