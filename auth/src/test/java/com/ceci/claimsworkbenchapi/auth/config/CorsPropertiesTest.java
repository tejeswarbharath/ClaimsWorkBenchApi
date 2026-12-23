package com.ceci.claimsworkbenchapi.auth.config;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CorsPropertiesTest {

    @Test
    void trimsWhitespaceStripsTrailingSlashesAndDeduplicatesOrigins() {
        CorsProperties props = new CorsProperties(List.of(
                " https://claimsworkbenchui.netlify.app/ ",
                "https://claimsworkbenchui.netlify.app",
                " ",
                "http://localhost:4200///"
        ));

        assertThat(props.allowedOrigins()).containsExactly(
                "https://claimsworkbenchui.netlify.app",
                "http://localhost:4200"
        );
    }

    @Test
    void defaultsToLocalhostWhenEmptyOrNull() {
        assertThat(new CorsProperties(null).allowedOrigins()).containsExactly("http://localhost:4200");
        assertThat(new CorsProperties(List.of("", "  ")).allowedOrigins()).containsExactly("http://localhost:4200");
    }
}
