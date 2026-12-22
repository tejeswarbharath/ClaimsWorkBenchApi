package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.Objects;

@Slf4j
@Component
@ConditionalOnProperty(name = "app.notifications.kafka.enabled", havingValue = "true")
public class ClaimNotificationConsumer {

    private final EmailDispatchService emailDispatchService;
    private final ObjectMapper objectMapper;

    @Autowired
    public ClaimNotificationConsumer(
            EmailDispatchService emailDispatchService,
            ObjectProvider<ObjectMapper> objectMapperProvider
    ) {
        this(
                emailDispatchService,
                objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().findAndAddModules().build())
        );
    }

    public ClaimNotificationConsumer(EmailDispatchService emailDispatchService, ObjectMapper objectMapper) {
        this.emailDispatchService = Objects.requireNonNull(emailDispatchService, "EmailDispatchService must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "ObjectMapper must not be null");
    }

    @KafkaListener(
            topics = "${app.notifications.kafka.topic:claims.notifications}",
            groupId = "${app.notifications.kafka.consumer-group-id:claims-workbench-notifications}"
    )
    public void onMessage(String payload) {
        if (payload == null || payload.isBlank()) {
            throw new IllegalArgumentException("Received empty Kafka notification payload");
        }

        ClaimNotificationEvent event;
        try {
            event = objectMapper.readValue(payload, ClaimNotificationEvent.class);
        } catch (JacksonException ex) {
            log.error("Failed to deserialize Kafka claim notification payload", ex);
            throw new IllegalStateException("Invalid Kafka claim notification payload", ex);
        }

        log.info("Consumed Kafka {} notification event {} for claim {}",
                event.type(), event.eventId(), event.claimId());
        emailDispatchService.dispatch(event);
    }
}
