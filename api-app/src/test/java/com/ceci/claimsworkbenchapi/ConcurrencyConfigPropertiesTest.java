package com.ceci.claimsworkbenchapi;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class ConcurrencyConfigPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer());

    @Test
    void shouldBindBaseHikariTomcatAndVirtualThreadDefaults() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            var env = context.getEnvironment();

            assertThat(env.getProperty("spring.threads.virtual.enabled", Boolean.class)).isTrue();
            assertThat(env.getProperty("server.tomcat.max-connections", Integer.class)).isEqualTo(8192);
            assertThat(env.getProperty("server.tomcat.accept-count", Integer.class)).isEqualTo(500);
            assertThat(env.getProperty("spring.datasource.hikari.maximum-pool-size", Integer.class)).isEqualTo(30);
            assertThat(env.getProperty("spring.datasource.hikari.minimum-idle", Integer.class)).isEqualTo(5);
            assertThat(env.getProperty("spring.datasource.hikari.connection-timeout", Long.class)).isEqualTo(10000L);
            assertThat(env.getProperty("spring.datasource.hikari.leak-detection-threshold", Long.class)).isEqualTo(15000L);
        });
    }

    @Test
    void shouldBindLocalAndTestHikariProfiles() {
        contextRunner
                .withPropertyValues("spring.profiles.active=local")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var env = context.getEnvironment();

                    assertThat(env.getProperty("spring.datasource.hikari.maximum-pool-size", Integer.class)).isEqualTo(15);
                    assertThat(env.getProperty("spring.datasource.hikari.leak-detection-threshold", Long.class)).isEqualTo(10000L);
                });

        contextRunner
                .withPropertyValues("spring.profiles.active=test")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var env = context.getEnvironment();

                    assertThat(env.getProperty("spring.datasource.hikari.maximum-pool-size", Integer.class)).isEqualTo(5);
                    assertThat(env.getProperty("spring.datasource.hikari.leak-detection-threshold", Long.class)).isZero();
                });
    }
}
