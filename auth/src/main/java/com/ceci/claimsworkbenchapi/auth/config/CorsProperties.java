package com.ceci.claimsworkbenchapi.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.Objects;

@ConfigurationProperties(prefix = "app.cors")
public record CorsProperties(List<String> allowedOrigins) {

    public CorsProperties {
        List<String> normalized = allowedOrigins == null
                ? List.of()
                : allowedOrigins.stream()
                        .filter(Objects::nonNull)
                        .map(String::trim)
                        .map(origin -> origin.replaceAll("/+$", ""))
                        .filter(origin -> !origin.isEmpty())
                        .distinct()
                        .toList();
        allowedOrigins = normalized.isEmpty()
                ? List.of("http://localhost:4200")
                : normalized;
    }
}
