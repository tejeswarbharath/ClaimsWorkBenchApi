package com.ceci.claimsworkbenchapi.notifications.config;

import com.ceci.claimsworkbenchapi.notifications.service.InvalidNotificationPayloadException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.SendResult;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaErrorHandlingTest {

    @Test
    void routesNonRetryableInvalidPayloadImmediatelyToDeadLetterTopic() {
        RecordingKafkaTemplate kafkaTemplate = new RecordingKafkaTemplate();
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        DefaultErrorHandler errorHandler = NotificationConfig.buildKafkaErrorHandler(
                kafkaTemplate,
                properties(3),
                metrics
        );

        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                "claims.notifications",
                0,
                12L,
                "claim-123",
                "{bad-json"
        );
        ListenerExecutionFailedException wrapped = new ListenerExecutionFailedException(
                "Listener failed",
                new InvalidNotificationPayloadException("Invalid Kafka claim notification payload", new RuntimeException("parse"))
        );

        boolean handled = errorHandler.handleOne(wrapped, record, stubConsumer(), stubContainer());

        assertThat(handled).isTrue();
        assertThat(kafkaTemplate.sentRecords).hasSize(1);
        ProducerRecord<String, String> dltRecord = kafkaTemplate.sentRecords.getFirst();
        assertThat(dltRecord.topic()).isEqualTo("claims.notifications.dlt");
        assertThat(dltRecord.key()).isEqualTo("claim-123");
        assertThat(dltRecord.value()).isEqualTo("{bad-json");
        assertThat(metrics.get("claims.notifications.consumer.dlt").counter().count()).isEqualTo(1.0d);
    }

    @Test
    void retriesTransientFailuresWithBackoffBeforeSendingToDeadLetterTopic() {
        RecordingKafkaTemplate kafkaTemplate = new RecordingKafkaTemplate();
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        DefaultErrorHandler errorHandler = NotificationConfig.buildKafkaErrorHandler(
                kafkaTemplate,
                properties(2),
                metrics
        );

        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                "claims.notifications",
                0,
                99L,
                "claim-456",
                "{\"eventId\":\"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa\"}"
        );
        ListenerExecutionFailedException transientFailure = new ListenerExecutionFailedException(
                "Listener failed",
                new IllegalStateException("Transient SMTP outage")
        );
        Consumer<?, ?> consumer = stubConsumer();
        MessageListenerContainer container = stubContainer();

        // Attempt 1 (initial) -> returns false (retrying, not yet recovered to DLT)
        assertThat(errorHandler.handleOne(transientFailure, record, consumer, container)).isFalse();
        assertThat(kafkaTemplate.sentRecords).isEmpty();

        // Attempt 2 (retry 1) -> returns false (still retrying, not yet recovered to DLT)
        assertThat(errorHandler.handleOne(transientFailure, record, consumer, container)).isFalse();
        assertThat(kafkaTemplate.sentRecords).isEmpty();

        // Attempt 3 (retry 2 exhausted) -> returns true and publishes to claims.notifications.dlt
        boolean handled = errorHandler.handleOne(transientFailure, record, consumer, container);

        assertThat(handled).isTrue();
        assertThat(kafkaTemplate.sentRecords).hasSize(1);
        assertThat(kafkaTemplate.sentRecords.getFirst().topic()).isEqualTo("claims.notifications.dlt");
        assertThat(kafkaTemplate.sentRecords.getFirst().key()).isEqualTo("claim-456");
        assertThat(metrics.get("claims.notifications.consumer.dlt").counter().count()).isEqualTo(1.0d);
    }

    private static NotificationProperties properties(int maxRetries) {
        return new NotificationProperties(
                new NotificationProperties.Kafka(
                        true,
                        "claims.notifications",
                        "claims-group",
                        "claims.notifications.dlt",
                        maxRetries,
                        100L,
                        400L
                ),
                null,
                null,
                "http://localhost:4200",
                "finance@protectyou-insurance.local",
                "Finance"
        );
    }

    private static Consumer<?, ?> stubConsumer() {
        return (Consumer<?, ?>) Proxy.newProxyInstance(
                Consumer.class.getClassLoader(),
                new Class<?>[]{Consumer.class},
                (proxy, method, args) -> null
        );
    }

    private static MessageListenerContainer stubContainer() {
        return (MessageListenerContainer) Proxy.newProxyInstance(
                MessageListenerContainer.class.getClassLoader(),
                new Class<?>[]{MessageListenerContainer.class},
                (proxy, method, args) -> method.getReturnType() == boolean.class ? false : null
        );
    }

    private static final class RecordingKafkaTemplate extends KafkaTemplate<String, String> {
        private final List<ProducerRecord<String, String>> sentRecords = new ArrayList<>();

        @SuppressWarnings("unchecked")
        RecordingKafkaTemplate() {
            super((ProducerFactory<String, String>) Proxy.newProxyInstance(
                    ProducerFactory.class.getClassLoader(),
                    new Class<?>[]{ProducerFactory.class},
                    (proxy, method, args) -> method.getReturnType() == boolean.class ? false : null
            ));
        }

        @Override
        public CompletableFuture<SendResult<String, String>> send(ProducerRecord<String, String> record) {
            sentRecords.add(record);
            return CompletableFuture.completedFuture(null);
        }
    }
}
