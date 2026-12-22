package com.ceci.claimsworkbenchapi.notifications.config;

import com.ceci.claimsworkbenchapi.notifications.service.InvalidNotificationPayloadException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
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
@EnableConfigurationProperties(NotificationProperties.class)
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

    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(name = "app.notifications.outbox.relay-enabled", havingValue = "true")
    static class OutboxSchedulingConfig {
    }
}
