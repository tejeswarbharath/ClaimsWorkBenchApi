package com.ceci.claimsworkbenchapi;

import com.ceci.claimsworkbenchapi.config.PostgresUrlNormalizationEnvironmentPostProcessor;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PostgresUrlNormalizationEnvironmentPostProcessorTest {

    private final PostgresUrlNormalizationEnvironmentPostProcessor postProcessor =
            new PostgresUrlNormalizationEnvironmentPostProcessor();

    @Test
    void normalizesNeonLibpqUriAndFallsBackBlankFlywayUrlToDatasourceUrl() {
        MockEnvironment env = new MockEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("renderEnv", Map.of(
                "spring.datasource.url",
                "postgresql://neondb_owner:p%40ss_123@ep-demo-pooler.us-east-2.aws.neon.tech/neondb?sslmode=require&prepareThreshold=0",
                "spring.datasource.username", "",
                "spring.datasource.password", "",
                "spring.flyway.url", "",
                "spring.flyway.user", "",
                "spring.flyway.password", ""
        )));

        postProcessor.postProcessEnvironment(env, new SpringApplication(ClaimsWorkBenchApiApplication.class));

        assertThat(env.getProperty("spring.datasource.url"))
                .isEqualTo("jdbc:postgresql://ep-demo-pooler.us-east-2.aws.neon.tech/neondb?sslmode=require&prepareThreshold=0");
        assertThat(env.getProperty("spring.datasource.username")).isEqualTo("neondb_owner");
        assertThat(env.getProperty("spring.datasource.password")).isEqualTo("p@ss_123");

        assertThat(env.getProperty("spring.flyway.url"))
                .isEqualTo("jdbc:postgresql://ep-demo-pooler.us-east-2.aws.neon.tech/neondb?sslmode=require&prepareThreshold=0");
        assertThat(env.getProperty("spring.flyway.user")).isEqualTo("neondb_owner");
        assertThat(env.getProperty("spring.flyway.password")).isEqualTo("p@ss_123");
    }

    @Test
    void normalizesSeparateDirectPostgresSchemeFlywayUrlPreservingExplicitCredentials() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("spring.datasource.url", "jdbc:postgresql://ep-demo-pooler.neon.tech/neondb?sslmode=require");
        env.setProperty("spring.datasource.username", "app_user");
        env.setProperty("spring.datasource.password", "app_pass");
        env.setProperty("spring.flyway.url", "postgres://ddl_user:ddl_pass@ep-demo.neon.tech:5432/neondb?sslmode=require");
        env.setProperty("spring.flyway.user", "");
        env.setProperty("spring.flyway.password", "");

        postProcessor.postProcessEnvironment(env, new SpringApplication(ClaimsWorkBenchApiApplication.class));

        assertThat(env.getProperty("spring.datasource.url"))
                .isEqualTo("jdbc:postgresql://ep-demo-pooler.neon.tech/neondb?sslmode=require");
        assertThat(env.getProperty("spring.datasource.username")).isEqualTo("app_user");
        assertThat(env.getProperty("spring.flyway.url"))
                .isEqualTo("jdbc:postgresql://ep-demo.neon.tech:5432/neondb?sslmode=require");
        assertThat(env.getProperty("spring.flyway.user")).isEqualTo("ddl_user");
        assertThat(env.getProperty("spring.flyway.password")).isEqualTo("ddl_pass");
    }

    @Test
    void leavesAlreadyValidJdbcUrlsUntouched() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("spring.datasource.url", "jdbc:postgresql://localhost:5432/claims_workbench");
        env.setProperty("spring.datasource.username", "postgres");
        env.setProperty("spring.datasource.password", "test");
        env.setProperty("spring.flyway.url", "jdbc:postgresql://localhost:5432/claims_workbench");
        env.setProperty("spring.flyway.user", "postgres");
        env.setProperty("spring.flyway.password", "test");

        postProcessor.postProcessEnvironment(env, new SpringApplication(ClaimsWorkBenchApiApplication.class));

        assertThat(env.getPropertySources().contains("normalizedPostgresUrlProperties")).isFalse();
    }
}
