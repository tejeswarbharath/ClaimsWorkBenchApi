package com.ceci.claimsworkbenchapi.notifications.config;

import com.ceci.claimsworkbenchapi.notifications.config.MailProvider;
import com.ceci.claimsworkbenchapi.notifications.service.InvalidNotificationPayloadException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ConsumerAwareRecordRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.Objects;

@Slf4j
@Configuration
@EnableConfigurationProperties({NotificationProperties.class, GmailApiProperties.class, BrevoProperties.class})
public class NotificationConfig {

    @Bean
    @ConditionalOnProperty(name = "app.notifications.kafka.enabled", havingValue = "true")
    public NewTopic claimNotificationsTopic(NotificationProperties properties) {
        return TopicBuilder.name(properties.kafka().topic())
                .partitions(1)
                .replicas(1)
                .build();
    }

    @Bean
    @ConditionalOnProperty(name = "app.notifications.kafka.enabled", havingValue = "true")
    public NewTopic claimNotificationsDltTopic(NotificationProperties properties) {
        return TopicBuilder.name(properties.kafka().dltTopic())
                .partitions(1)
                .replicas(1)
                .build();
    }

    @Bean
    @ConditionalOnProperty(name = "app.notifications.kafka.enabled", havingValue = "true")
    public CommonErrorHandler claimNotificationErrorHandler(
            KafkaOperations<String, String> kafkaOperations,
            NotificationProperties properties,
            ObjectProvider<MeterRegistry> meterRegistryProvider
    ) {
        return buildKafkaErrorHandler(
                kafkaOperations,
                properties,
                meterRegistryProvider.getIfAvailable(SimpleMeterRegistry::new)
        );
    }

    public static DefaultErrorHandler buildKafkaErrorHandler(
            KafkaOperations<?, ?> kafkaOperations,
            NotificationProperties properties,
            MeterRegistry meterRegistry
    ) {
        Objects.requireNonNull(kafkaOperations, "KafkaOperations must not be null");
        Objects.requireNonNull(properties, "NotificationProperties must not be null");
        MeterRegistry registry = Objects.requireNonNull(meterRegistry, "MeterRegistry must not be null");

        String dltTopic = properties.kafka().dltTopic();
        Counter dltCounter = Counter.builder("claims.notifications.consumer.dlt")
                .description("Number of claim notification Kafka records routed to the dead-letter topic")
                .register(registry);

        DeadLetterPublishingRecoverer delegateRecoverer = new DeadLetterPublishingRecoverer(
                kafkaOperations,
                (record, ex) -> new TopicPartition(dltTopic, -1)
        );
        delegateRecoverer.setVerifyPartition(false);

        ConsumerAwareRecordRecoverer trackingRecoverer = new ConsumerAwareRecordRecoverer() {
            @Override
            public void accept(ConsumerRecord<?, ?> record, Consumer<?, ?> consumer, Exception exception) {
                dltCounter.increment();
                log.error(
                        "Routing Kafka record topic={} partition={} offset={} key={} to DLT {}",
                        record.topic(),
                        record.partition(),
                        record.offset(),
                        record.key(),
                        dltTopic,
                        exception
                );
                delegateRecoverer.accept(record, consumer, exception);
            }

            @Override
            public void accept(ConsumerRecord<?, ?> record, Exception exception) {
                accept(record, null, exception);
            }
        };

        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(
                properties.kafka().consumerMaxRetries()
        );
        backOff.setInitialInterval(properties.kafka().consumerRetryInitialIntervalMs());
        backOff.setMultiplier(2.0);
        backOff.setMaxInterval(properties.kafka().consumerRetryMaxIntervalMs());

        DefaultErrorHandler errorHandler = new DefaultErrorHandler(trackingRecoverer, backOff);
        errorHandler.addNotRetryableExceptions(
                IllegalArgumentException.class,
                InvalidNotificationPayloadException.class
        );
        errorHandler.setCommitRecovered(true);
        return errorHandler;
    }

    @Bean
    @ConditionalOnProperty(name = "app.notifications.mail.enabled", havingValue = "true")
    public InitializingBean mailConfigurationValidator(
            Environment env,
            NotificationProperties properties,
            GmailApiProperties gmailApiProperties,
            BrevoProperties brevoProperties
    ) {
        return () -> validateMailConfiguration(env, properties, gmailApiProperties, brevoProperties);
    }

    static void validateMailConfiguration(
            Environment env,
            NotificationProperties properties,
            GmailApiProperties gmailApiProperties,
            BrevoProperties brevoProperties
    ) {
        MailProvider provider = MailProvider.fromProperty(
                env.getProperty("app.notifications.mail.provider", "smtp")
        );
        if (provider == MailProvider.BREVO) {
            if (!brevoProperties.hasApiKey()) {
                log.warn(
                        "Outbound mail is enabled with provider=brevo, but BREVO_API_KEY is blank; emails will retry/fail until a Brevo API key is supplied."
                );
            }
            String senderEmail = brevoProperties.senderEmail();
            String fallbackFrom = properties.mail().from();
            String smtpUser = env.getProperty("spring.mail.username", "");
            boolean hasVerifiedSender = !senderEmail.isBlank()
                    || (!fallbackFrom.isBlank() && !fallbackFrom.toLowerCase().endsWith(".local"))
                    || smtpUser.contains("@");
            if (!hasVerifiedSender) {
                log.warn(
                        "Outbound mail is enabled with provider=brevo, but no verified sender email is configured (set BREVO_SENDER_EMAIL or NOTIFICATIONS_MAIL_FROM to your verified Brevo sender)."
                );
            }
            if (properties.financeRecipientEmail().toLowerCase().endsWith(".local")) {
                log.warn(
                        "FINANCE_NOTIFICATION_EMAIL is still set to local placeholder '{}'; Director-approved finance review emails cannot deliver externally via Brevo until set to a real inbox.",
                        properties.financeRecipientEmail()
                );
            }
            return;
        }
        if (provider == MailProvider.GMAIL_API) {
            if (!gmailApiProperties.hasCredentials()) {
                log.warn(
                        "Outbound mail is enabled with provider=gmail-api, but GMAIL_API_CLIENT_ID, GMAIL_API_CLIENT_SECRET, or GMAIL_API_REFRESH_TOKEN is blank; emails will retry/fail until OAuth2 credentials are supplied."
                );
            }
            return;
        }

        String host = env.getProperty("spring.mail.host", "localhost");
        int port = env.getProperty("spring.mail.port", Integer.class, 1025);
        boolean auth = Boolean.parseBoolean(env.getProperty("spring.mail.properties.mail.smtp.auth", "false"));
        boolean starttls = Boolean.parseBoolean(
                env.getProperty("spring.mail.properties.mail.smtp.starttls.enable", "false")
        );
        String username = env.getProperty("spring.mail.username", "");
        String password = env.getProperty("spring.mail.password", "");

        if (auth && (username.isBlank() || password.isBlank())) {
            log.warn(
                    "Outbound mail is enabled (host={}:{}, auth=true) but MAIL_USERNAME or MAIL_PASSWORD is blank; emails will retry/fail until SMTP credentials are supplied.",
                    host,
                    port
            );
        }
        if ("smtp.gmail.com".equalsIgnoreCase(host) && (!auth || !starttls || port == 1025)) {
            log.warn(
                    "Gmail SMTP host configured (host={}, port={}, auth={}, starttls={}); recommended Option A settings are MAIL_PORT=587, MAIL_SMTP_AUTH=true, MAIL_SMTP_STARTTLS=true.",
                    host,
                    port,
                    auth,
                    starttls
            );
        }
        if (properties.mail().enabled() && log.isDebugEnabled()) {
            log.debug("Mail configuration validated for host={}:{} auth={} starttls={}", host, port, auth, starttls);
        }
    }

    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(name = "app.notifications.outbox.relay-enabled", havingValue = "true")
    static class OutboxSchedulingConfig {
    }
}
