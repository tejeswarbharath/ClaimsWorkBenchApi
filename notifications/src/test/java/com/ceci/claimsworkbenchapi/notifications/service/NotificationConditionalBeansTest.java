package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.config.NotificationConfig;
import com.ceci.claimsworkbenchapi.notifications.repository.ProcessedEventRepository;
import com.ceci.claimsworkbenchapi.notifications.repository.TransactionalOutboxRepository;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;

import java.lang.reflect.Proxy;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationConditionalBeansTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(
                    NotificationConfig.class,
                    EmailDispatchService.class,
                    GmailApiClient.class,
                    BrevoClient.class,
                    LoggingClaimNotificationPublisher.class,
                    KafkaClaimNotificationProducer.class,
                    OutboxClaimNotificationPublisher.class,
                    OutboxRelayService.class,
                    ClaimNotificationConsumer.class,
                    StubKafkaTemplateConfig.class
            );

    @Test
    void registersFallbackPublisherWhenKafkaDisabled() {
        contextRunner
                .withPropertyValues("app.notifications.kafka.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(LoggingClaimNotificationPublisher.class);
                    assertThat(context).hasSingleBean(ClaimNotificationPort.class);
                    assertThat(context).doesNotHaveBean(KafkaClaimNotificationProducer.class);
                    assertThat(context).doesNotHaveBean(ClaimNotificationConsumer.class);
                    assertThat(context).doesNotHaveBean(NewTopic.class);
                    assertThat(context).doesNotHaveBean(CommonErrorHandler.class);
                });
    }

    @Test
    void registersKafkaProducerConsumerDltTopicAndErrorHandlerWhenKafkaEnabled() {
        contextRunner
                .withPropertyValues(
                        "app.notifications.kafka.enabled=true",
                        "app.notifications.kafka.topic=claims.notifications.custom"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(KafkaClaimNotificationProducer.class);
                    assertThat(context).hasSingleBean(ClaimNotificationConsumer.class);
                    assertThat(context).hasSingleBean(ClaimNotificationPort.class);
                    assertThat(context).doesNotHaveBean(LoggingClaimNotificationPublisher.class);
                    assertThat(context).hasSingleBean(CommonErrorHandler.class);
                    assertThat(context.getBean(CommonErrorHandler.class)).isInstanceOf(DefaultErrorHandler.class);
                    assertThat(context).doesNotHaveBean(OutboxClaimNotificationPublisher.class);

                    Map<String, NewTopic> topics = context.getBeansOfType(NewTopic.class);
                    assertThat(topics.values())
                            .extracting(NewTopic::name)
                            .containsExactlyInAnyOrder("claims.notifications.custom", "claims.notifications.custom.dlt");
                });
    }

    @Test
    void registersOutboxPublisherAsPrimaryPortAndRelayWhenOutboxEnabled() {
        contextRunner
                .withPropertyValues(
                        "app.notifications.kafka.enabled=true",
                        "app.notifications.outbox.enabled=true",
                        "app.notifications.outbox.relay-enabled=false"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(OutboxClaimNotificationPublisher.class);
                    assertThat(context).hasSingleBean(OutboxRelayService.class);
                    assertThat(context).hasSingleBean(KafkaClaimNotificationProducer.class);
                    assertThat(context).hasSingleBean(CommonErrorHandler.class);
                    assertThat(context.getBean(ClaimNotificationPort.class))
                            .isInstanceOf(OutboxClaimNotificationPublisher.class);
                    assertThat(context).doesNotHaveBean("mailConfigurationValidator");
                });
    }

    @Test
    void registersMailConfigurationValidatorOnlyWhenMailDispatchEnabled() {
        contextRunner
                .withPropertyValues(
                        "app.notifications.mail.enabled=true",
                        "spring.mail.host=smtp.gmail.com",
                        "spring.mail.port=587",
                        "spring.mail.username=claims@example.com",
                        "spring.mail.properties.mail.smtp.auth=true",
                        "spring.mail.properties.mail.smtp.starttls.enable=true"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasBean("mailConfigurationValidator");
                });

        contextRunner
                .withPropertyValues(
                        "app.notifications.mail.enabled=true",
                        "app.notifications.mail.provider=gmail-api",
                        "app.notifications.gmail-api.client-id=demo-client",
                        "app.notifications.gmail-api.client-secret=demo-secret",
                        "app.notifications.gmail-api.refresh-token=demo-refresh"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasBean("mailConfigurationValidator");
                    assertThat(context).hasSingleBean(GmailApiClient.class);
                });

        contextRunner
                .withPropertyValues(
                        "app.notifications.mail.enabled=true",
                        "app.notifications.mail.provider=brevo",
                        "app.notifications.brevo.api-key=xkeysib-demo",
                        "app.notifications.brevo.sender-email=claims@example.com"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasBean("mailConfigurationValidator");
                    assertThat(context).hasSingleBean(BrevoClient.class);
                });
    }

    @Configuration
    static class StubKafkaTemplateConfig {

        @Bean
        TransactionalOutboxRepository transactionalOutboxRepository() {
            return proxyRepo(TransactionalOutboxRepository.class, "StubTransactionalOutboxRepository");
        }

        @Bean
        ProcessedEventRepository processedEventRepository() {
            return proxyRepo(ProcessedEventRepository.class, "StubProcessedEventRepository");
        }

        private static <T> T proxyRepo(Class<T> iface, String label) {
            return iface.cast(Proxy.newProxyInstance(
                    iface.getClassLoader(),
                    new Class<?>[]{iface},
                    (proxy, method, args) -> {
                        if (method.getDeclaringClass() == Object.class) {
                            return switch (method.getName()) {
                                case "hashCode" -> System.identityHashCode(proxy);
                                case "equals" -> proxy == args[0];
                                case "toString" -> label;
                                default -> null;
                            };
                        }
                        return null;
                    }
            ));
        }

        @Bean
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafkaTemplate() {
            ProducerFactory<String, String> pf = (ProducerFactory<String, String>) Proxy.newProxyInstance(
                    ProducerFactory.class.getClassLoader(),
                    new Class<?>[]{ProducerFactory.class},
                    (proxy, method, args) -> method.getReturnType() == boolean.class ? false : null
            );
            return new KafkaTemplate<>(pf);
        }
    }
}
