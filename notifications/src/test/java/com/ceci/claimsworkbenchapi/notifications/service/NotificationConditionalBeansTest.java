package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.config.NotificationConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;

import java.lang.reflect.Proxy;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationConditionalBeansTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(
                    NotificationConfig.class,
                    EmailDispatchService.class,
                    LoggingClaimNotificationPublisher.class,
                    KafkaClaimNotificationProducer.class,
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
                });
    }

    @Test
    void registersKafkaProducerConsumerAndTopicWhenKafkaEnabled() {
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
                    assertThat(context).hasSingleBean(NewTopic.class);
                    assertThat(context.getBean(NewTopic.class).name()).isEqualTo("claims.notifications.custom");
                });
    }

    @Configuration
    static class StubKafkaTemplateConfig {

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
