package com.ceci.claimsworkbenchapi;

import com.ceci.claimsworkbenchapi.auth.config.CorsProperties;
import com.ceci.claimsworkbenchapi.auth.config.JwtProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class AuthConfigPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(PropertiesConfig.class);

    @Test
    void shouldBindBaseProfileAuthCorsAndJwtProperties() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            JwtProperties jwt = context.getBean(JwtProperties.class);
            CorsProperties cors = context.getBean(CorsProperties.class);

            assertThat(jwt.secret()).hasSizeGreaterThanOrEqualTo(32);
            assertThat(jwt.expirationMinutes()).isPositive();
            assertThat(jwt.issuer()).isNotBlank();
            assertThat(cors.allowedOrigins()).containsExactly("http://localhost:4200");
            assertThat(context.getEnvironment().getProperty("app.auth.seed-dummy-users", Boolean.class))
                    .isTrue();
        });
    }

    @Test
    void shouldBindLocalProfileAuthCorsAndJwtProperties() {
        contextRunner
                .withPropertyValues("spring.profiles.active=local")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    JwtProperties jwt = context.getBean(JwtProperties.class);
                    CorsProperties cors = context.getBean(CorsProperties.class);

                    assertThat(jwt.secret()).hasSizeGreaterThanOrEqualTo(32);
                    assertThat(jwt.expirationMinutes()).isPositive();
                    assertThat(jwt.issuer()).isNotBlank();
                    assertThat(cors.allowedOrigins())
                            .containsExactly("http://localhost:4200", "http://127.0.0.1:4200");
                    assertThat(context.getEnvironment().getProperty("app.auth.seed-dummy-users", Boolean.class))
                            .isTrue();
                });
    }

    @Test
    void shouldBindTestProfileWithDummyUserSeedingDisabled() {
        contextRunner
                .withPropertyValues("spring.profiles.active=test")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    JwtProperties jwt = context.getBean(JwtProperties.class);
                    CorsProperties cors = context.getBean(CorsProperties.class);

                    assertThat(jwt.secret()).hasSizeGreaterThanOrEqualTo(32);
                    assertThat(jwt.expirationMinutes()).isEqualTo(60L);
                    assertThat(jwt.issuer()).isEqualTo("claims-workbench-api-test");
                    assertThat(cors.allowedOrigins()).containsExactly("http://localhost:4200");
                    assertThat(context.getEnvironment().getProperty("app.auth.seed-dummy-users", Boolean.class))
                            .isFalse();
                });
    }

    @Configuration
    @EnableConfigurationProperties({JwtProperties.class, CorsProperties.class})
    static class PropertiesConfig {
    }
}
