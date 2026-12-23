package com.ceci.claimsworkbenchapi.config;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Normalizes NeonDB / Render {@code postgresql://} or {@code postgres://} connection URIs into
 * {@code jdbc:postgresql://...} URLs and ensures blank {@code FLYWAY_DB_*} overrides safely fall back
 * to the primary datasource configuration before Flyway and HikariCP initialize.
 */
public class PostgresUrlNormalizationEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    static final String PROPERTY_SOURCE_NAME = "normalizedPostgresUrlProperties";

    private static final String DS_URL = "spring.datasource.url";
    private static final String DS_USER = "spring.datasource.username";
    private static final String DS_PASS = "spring.datasource.password";
    private static final String FLYWAY_URL = "spring.flyway.url";
    private static final String FLYWAY_USER = "spring.flyway.user";
    private static final String FLYWAY_PASS = "spring.flyway.password";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Map<String, Object> overrides = new LinkedHashMap<>();

        String rawDsUrl = trimToNull(environment.getProperty(DS_URL));
        String currentDsUser = trimToNull(environment.getProperty(DS_USER));
        String currentDsPass = trimToNull(environment.getProperty(DS_PASS));

        NormalizedDatabaseUrl normalizedDs = normalizeDatabaseUrl(rawDsUrl);
        String effectiveDsUrl = normalizedDs.jdbcUrl() != null ? normalizedDs.jdbcUrl() : rawDsUrl;
        String effectiveDsUser = currentDsUser != null ? currentDsUser : normalizedDs.username();
        String effectiveDsPass = currentDsPass != null ? currentDsPass : normalizedDs.password();

        if (normalizedDs.changed()) {
            overrides.put(DS_URL, normalizedDs.jdbcUrl());
        }
        if (currentDsUser == null && normalizedDs.username() != null) {
            overrides.put(DS_USER, normalizedDs.username());
        }
        if (currentDsPass == null && normalizedDs.password() != null) {
            overrides.put(DS_PASS, normalizedDs.password());
        }

        String rawFlywayUrl = trimToNull(environment.getProperty(FLYWAY_URL));
        String currentFlywayUser = trimToNull(environment.getProperty(FLYWAY_USER));
        String currentFlywayPass = trimToNull(environment.getProperty(FLYWAY_PASS));

        if (rawFlywayUrl == null) {
            if (effectiveDsUrl != null) {
                overrides.put(FLYWAY_URL, effectiveDsUrl);
            }
        } else {
            NormalizedDatabaseUrl normalizedFlyway = normalizeDatabaseUrl(rawFlywayUrl);
            if (normalizedFlyway.changed()) {
                overrides.put(FLYWAY_URL, normalizedFlyway.jdbcUrl());
            }
            if (currentFlywayUser == null && normalizedFlyway.username() != null) {
                currentFlywayUser = normalizedFlyway.username();
                overrides.put(FLYWAY_USER, currentFlywayUser);
            }
            if (currentFlywayPass == null && normalizedFlyway.password() != null) {
                currentFlywayPass = normalizedFlyway.password();
                overrides.put(FLYWAY_PASS, currentFlywayPass);
            }
        }

        if (currentFlywayUser == null && effectiveDsUser != null) {
            overrides.put(FLYWAY_USER, effectiveDsUser);
        }
        if (currentFlywayPass == null && effectiveDsPass != null) {
            overrides.put(FLYWAY_PASS, effectiveDsPass);
        }

        if (!overrides.isEmpty()) {
            environment.getPropertySources().addFirst(new MapPropertySource(PROPERTY_SOURCE_NAME, overrides));
        }
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    static NormalizedDatabaseUrl normalizeDatabaseUrl(String rawUrl) {
        String candidate = trimToNull(rawUrl);
        if (candidate == null) {
            return new NormalizedDatabaseUrl(null, null, null, false);
        }

        String lower = candidate.toLowerCase(Locale.ROOT);
        if (lower.startsWith("jdbc:")) {
            return new NormalizedDatabaseUrl(candidate, null, null, false);
        }
        if (!lower.startsWith("postgresql://") && !lower.startsWith("postgres://")) {
            return new NormalizedDatabaseUrl(candidate, null, null, false);
        }

        URI uri;
        try {
            uri = URI.create(candidate);
        } catch (IllegalArgumentException ex) {
            return new NormalizedDatabaseUrl(candidate, null, null, false);
        }

        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            return new NormalizedDatabaseUrl(candidate, null, null, false);
        }

        String username = null;
        String password = null;
        String rawUserInfo = uri.getRawUserInfo();
        if (rawUserInfo != null && !rawUserInfo.isBlank()) {
            int colonIdx = rawUserInfo.indexOf(':');
            if (colonIdx >= 0) {
                username = urlDecodeOrNull(rawUserInfo.substring(0, colonIdx));
                password = urlDecodeOrNull(rawUserInfo.substring(colonIdx + 1));
            } else {
                username = urlDecodeOrNull(rawUserInfo);
            }
        }

        StringBuilder jdbc = new StringBuilder("jdbc:postgresql://").append(host);
        if (uri.getPort() > 0) {
            jdbc.append(':').append(uri.getPort());
        }
        if (uri.getRawPath() != null && !uri.getRawPath().isEmpty()) {
            jdbc.append(uri.getRawPath());
        }
        if (uri.getRawQuery() != null && !uri.getRawQuery().isEmpty()) {
            jdbc.append('?').append(uri.getRawQuery());
        }

        return new NormalizedDatabaseUrl(jdbc.toString(), username, password, true);
    }

    private static String urlDecodeOrNull(String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return null;
        }
        try {
            return URLDecoder.decode(encoded, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return encoded;
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    record NormalizedDatabaseUrl(String jdbcUrl, String username, String password, boolean changed) {
    }
}
