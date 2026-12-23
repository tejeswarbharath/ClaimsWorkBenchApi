package com.ceci.claimsworkbenchapi;

import com.ceci.claimsworkbenchapi.auth.config.JwtProperties;
import com.ceci.claimsworkbenchapi.common.cache.CacheProperties;
import com.ceci.claimsworkbenchapi.documents.config.DocumentStorageProperties;
import com.ceci.claimsworkbenchapi.documents.config.GcsCredentialsProperties;
import com.ceci.claimsworkbenchapi.notifications.config.BrevoProperties;
import com.ceci.claimsworkbenchapi.notifications.config.GmailApiProperties;
import com.ceci.claimsworkbenchapi.notifications.config.NotificationProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class ProdProfilePropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(ProdPropertiesConfig.class);

    @Test
    void shouldBindNeonDbDatasourceHikariFlywayAndProdDefaults() {
        contextRunner
                .withPropertyValues(
                        "spring.profiles.active=prod",
                        "DB_URL=jdbc:postgresql://ep-demo-pooler.us-east-2.aws.neon.tech/claims_workbench?sslmode=require&prepareThreshold=0",
                        "DB_USERNAME=neondb_owner",
                        "DB_PASSWORD=super-secret-neon-pass",
                        "FLYWAY_DB_URL=jdbc:postgresql://ep-demo.us-east-2.aws.neon.tech/claims_workbench?sslmode=require",
                        "JWT_SECRET=prod-jwt-secret-key-at-least-32-characters-long"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();

                    assertThat(context.getEnvironment().getProperty("spring.datasource.url"))
                            .isEqualTo("jdbc:postgresql://ep-demo-pooler.us-east-2.aws.neon.tech/claims_workbench?sslmode=require&prepareThreshold=0");
                    assertThat(context.getEnvironment().getProperty("spring.flyway.url"))
                            .isEqualTo("jdbc:postgresql://ep-demo.us-east-2.aws.neon.tech/claims_workbench?sslmode=require");
                    assertThat(context.getEnvironment().getProperty("spring.datasource.hikari.max-lifetime", Long.class))
                            .isEqualTo(300000L);
                    assertThat(context.getEnvironment().getProperty("app.auth.seed-dummy-users", Boolean.class))
                            .isFalse();
                    assertThat(context.getEnvironment().getProperty("springdoc.swagger-ui.enabled", Boolean.class))
                            .isFalse();

                    assertThat(context.getEnvironment().getProperty("spring.mail.host"))
                            .isEqualTo("smtp.gmail.com");
                    assertThat(context.getEnvironment().getProperty("spring.mail.port", Integer.class))
                            .isEqualTo(587);
                    assertThat(context.getEnvironment().getProperty("spring.mail.properties.mail.smtp.auth", Boolean.class))
                            .isTrue();
                    assertThat(context.getEnvironment().getProperty("spring.mail.properties.mail.smtp.starttls.enable", Boolean.class))
                            .isTrue();
                    assertThat(context.getEnvironment().getProperty("spring.mail.properties.mail.smtp.starttls.required", Boolean.class))
                            .isTrue();
                    assertThat(context.getEnvironment().getProperty("spring.mail.properties.mail.smtp.connectiontimeout", Integer.class))
                            .isEqualTo(5000);
                    assertThat(context.getEnvironment().getProperty("spring.mail.properties.mail.smtp.timeout", Integer.class))
                            .isEqualTo(3000);
                    assertThat(context.getEnvironment().getProperty("spring.mail.properties.mail.smtp.writetimeout", Integer.class))
                            .isEqualTo(5000);

                    JwtProperties jwt = context.getBean(JwtProperties.class);
                    DocumentStorageProperties storage = context.getBean(DocumentStorageProperties.class);
                    NotificationProperties notifications = context.getBean(NotificationProperties.class);
                    CacheProperties cache = context.getBean(CacheProperties.class);

                    assertThat(jwt.secret()).hasSizeGreaterThanOrEqualTo(32);
                    assertThat(storage.mode()).isEqualTo(DocumentStorageProperties.StorageMode.GCS);
                    assertThat(context.getBean(GcsCredentialsProperties.class)).isNotNull();
                    assertThat(notifications.kafka().enabled()).isFalse();
                    assertThat(notifications.financeRecipientEmail()).isEqualTo("tejeswarbharath@gmail.com");
                    assertThat(context.getEnvironment().getProperty("app.notifications.mail.provider"))
                            .isEqualTo("brevo");
                    assertThat(context.getBean(BrevoProperties.class).apiBaseUrl())
                            .isEqualTo("https://api.brevo.com");
                    assertThat(context.getBean(GmailApiProperties.class).apiBaseUrl())
                            .isEqualTo("https://gmail.googleapis.com");
                    assertThat(cache.isEnabled()).isTrue();
                    assertThat(cache.claimsDetail().maximumSize()).isEqualTo(10_000L);
                });
    }

    @Configuration
    @EnableConfigurationProperties({
            JwtProperties.class,
            DocumentStorageProperties.class,
            GcsCredentialsProperties.class,
            NotificationProperties.class,
            GmailApiProperties.class,
            BrevoProperties.class,
            CacheProperties.class
    })
    static class ProdPropertiesConfig {
    }
}
