package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.config.NotificationProperties;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;

@Slf4j
@Service
@ConditionalOnProperty(name = "app.notifications.kafka.enabled", havingValue = "true")
public class KafkaClaimNotificationProducer implements ClaimNotificationPort {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final NotificationProperties properties;

    @Autowired
    public KafkaClaimNotificationProducer(
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            NotificationProperties properties
    ) {
        this(
                kafkaTemplate,
                objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().findAndAddModules().build()),
                properties
        );
    }

    public KafkaClaimNotificationProducer(
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            NotificationProperties properties
    ) {
        this.kafkaTemplate = Objects.requireNonNull(kafkaTemplate, "KafkaTemplate must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "ObjectMapper must not be null");
        this.properties = Objects.requireNonNull(properties, "NotificationProperties must not be null");
    }

    @Override
    public void publish(ClaimNotificationEvent event) {
        Objects.requireNonNull(event, "ClaimNotificationEvent must not be null");
        Objects.requireNonNull(event.claimId(), "claimId must not be null");
        Objects.requireNonNull(event.type(), "type must not be null");

        ClaimNotificationEvent normalized = event.normalized();
        String payload;
        try {
            payload = objectMapper.writeValueAsString(normalized);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize claim notification event " + normalized.eventId(), ex);
        }

        String topic = properties.kafka().topic();
        String key = normalized.claimId().toString();
        CompletableFuture<SendResult<String, String>> future = kafkaTemplate.send(topic, key, payload);
        if (future != null) {
            future.whenComplete((result, ex) -> {
                if (ex != null) {
                    log.error("Failed to publish {} notification for claim {} to Kafka topic {}",
                            normalized.type(), key, topic, ex);
                } else if (result != null && result.getRecordMetadata() != null) {
                    log.info("Published {} notification for claim {} to Kafka topic={} partition={} offset={}",
                            normalized.type(),
                            key,
                            topic,
                            result.getRecordMetadata().partition(),
                            result.getRecordMetadata().offset());
                } else {
                    log.info("Published {} notification for claim {} to Kafka topic={}",
                            normalized.type(), key, topic);
                }
            });
        }
    }
}
