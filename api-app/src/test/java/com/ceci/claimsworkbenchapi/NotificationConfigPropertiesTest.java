package com.ceci.claimsworkbenchapi;

import com.ceci.claimsworkbenchapi.notifications.config.NotificationProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationConfigPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(PropertiesConfig.class);

    @Test
    void shouldBindBaseProfileWithKafkaAndMailSafeDisabledByDefault() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            NotificationProperties props = context.getBean(NotificationProperties.class);

            assertThat(props.kafka().enabled()).isFalse();
            assertThat(props.kafka().topic()).isEqualTo("claims.notifications");
            assertThat(props.kafka().dltTopic()).isEqualTo("claims.notifications.dlt");
            assertThat(props.kafka().consumerGroupId()).isEqualTo("claims-workbench-notifications");
            assertThat(props.kafka().consumerMaxRetries()).isEqualTo(3);
            assertThat(props.mail().enabled()).isFalse();
            assertThat(props.mail().from()).isEqualTo("noreply@protectyou-insurance.local");
            assertThat(props.appBaseUrl()).isEqualTo("http://localhost:4200");
            assertThat(props.financeRecipientEmail()).isEqualTo("finance@protectyou-insurance.local");
            assertThat(props.outbox().enabled()).isTrue();
            assertThat(props.outbox().relayEnabled()).isTrue();
            assertThat(props.outbox().maxAttempts()).isEqualTo(5);
        });
    }

    @Test
    void shouldBindLocalProfileWithKafkaAndMailEnabledForDockerCompose() {
        contextRunner
                .withPropertyValues("spring.profiles.active=local")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    NotificationProperties props = context.getBean(NotificationProperties.class);

                    assertThat(props.kafka().enabled()).isTrue();
                    assertThat(props.kafka().topic()).isEqualTo("claims.notifications");
                    assertThat(props.kafka().dltTopic()).isEqualTo("claims.notifications.dlt");
                    assertThat(props.kafka().consumerMaxRetries()).isEqualTo(3);
                    assertThat(props.mail().enabled()).isTrue();
                    assertThat(context.getEnvironment().getProperty("spring.kafka.bootstrap-servers"))
                            .isEqualTo("localhost:9092");
                    assertThat(context.getEnvironment().getProperty("spring.mail.host"))
                            .isEqualTo("localhost");
                    assertThat(context.getEnvironment().getProperty("spring.mail.port", Integer.class))
                            .isEqualTo(1025);
                    assertThat(props.outbox().enabled()).isTrue();
                    assertThat(props.outbox().relayEnabled()).isTrue();
                });
    }

    @Test
    void shouldBindTestProfileWithKafkaAndMailDisabled() {
        contextRunner
                .withPropertyValues(
                        "spring.profiles.active=test",
                        "MAIL_HOST=smtp.gmail.com",
                        "MAIL_PORT=587"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    NotificationProperties props = context.getBean(NotificationProperties.class);

                    assertThat(props.kafka().enabled()).isFalse();
                    assertThat(props.kafka().topic()).isEqualTo("claims.notifications.test");
                    assertThat(props.kafka().dltTopic()).isEqualTo("claims.notifications.test.dlt");
                    assertThat(props.kafka().consumerMaxRetries()).isEqualTo(2);
                    assertThat(props.mail().enabled()).isFalse();
                    assertThat(context.getEnvironment().getProperty("spring.mail.host")).isEqualTo("localhost");
                    assertThat(context.getEnvironment().getProperty("spring.mail.port", Integer.class)).isEqualTo(1025);
                    assertThat(context.getEnvironment().getProperty("spring.mail.properties.mail.smtp.auth", Boolean.class)).isFalse();
                    assertThat(context.getEnvironment().getProperty("spring.kafka.listener.auto-startup", Boolean.class))
                            .isFalse();
                    assertThat(props.outbox().enabled()).isFalse();
                    assertThat(props.outbox().relayEnabled()).isFalse();
                });
    }

    @Test
    void shouldAllowOptionAGmailSmtpOverridesInLocalProfile() {
        contextRunner
                .withPropertyValues(
                        "spring.profiles.active=local",
                        "MAIL_HOST=smtp.gmail.com",
                        "MAIL_PORT=587",
                        "MAIL_USERNAME=tejeswarbharath@gmail.com",
                        "MAIL_SMTP_AUTH=true",
                        "MAIL_SMTP_STARTTLS=true",
                        "MAIL_SMTP_STARTTLS_REQUIRED=true",
                        "MAIL_SMTP_CONNECTION_TIMEOUT_MS=5000",
                        "MAIL_SMTP_READ_TIMEOUT_MS=3000",
                        "MAIL_SMTP_WRITE_TIMEOUT_MS=5000"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var env = context.getEnvironment();
                    assertThat(env.getProperty("spring.mail.host")).isEqualTo("smtp.gmail.com");
                    assertThat(env.getProperty("spring.mail.port", Integer.class)).isEqualTo(587);
                    assertThat(env.getProperty("spring.mail.username")).isEqualTo("tejeswarbharath@gmail.com");
                    assertThat(env.getProperty("spring.mail.properties.mail.smtp.auth", Boolean.class)).isTrue();
                    assertThat(env.getProperty("spring.mail.properties.mail.smtp.starttls.enable", Boolean.class)).isTrue();
                    assertThat(env.getProperty("spring.mail.properties.mail.smtp.starttls.required", Boolean.class)).isTrue();
                    assertThat(env.getProperty("spring.mail.properties.mail.smtp.connectiontimeout", Integer.class)).isEqualTo(5000);
                    assertThat(env.getProperty("spring.mail.properties.mail.smtp.timeout", Integer.class)).isEqualTo(3000);
                    assertThat(env.getProperty("spring.mail.properties.mail.smtp.writetimeout", Integer.class)).isEqualTo(5000);
                });
    }

    @Configuration
    @EnableConfigurationProperties(NotificationProperties.class)
    static class PropertiesConfig {
    }
}
