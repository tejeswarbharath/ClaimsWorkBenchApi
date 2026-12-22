package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.config.NotificationProperties;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import com.ceci.claimsworkbenchapi.notifications.entity.OutboxStatus;
import com.ceci.claimsworkbenchapi.notifications.entity.TransactionalOutbox;
import com.ceci.claimsworkbenchapi.notifications.repository.TransactionalOutboxRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Objects;

@Slf4j
@Primary
@Service
@ConditionalOnProperty(name = "app.notifications.outbox.enabled", havingValue = "true")
public class OutboxClaimNotificationPublisher implements ClaimNotificationPort {

    private final TransactionalOutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final NotificationProperties properties;
    private final Counter enqueuedCounter;

    @Autowired
    public OutboxClaimNotificationPublisher(
            TransactionalOutboxRepository outboxRepository,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            NotificationProperties properties,
            ObjectProvider<MeterRegistry> meterRegistryProvider
    ) {
        this(
                outboxRepository,
                objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().findAndAddModules().build()),
                properties,
                meterRegistryProvider.getIfAvailable(SimpleMeterRegistry::new)
        );
    }

    public OutboxClaimNotificationPublisher(
            TransactionalOutboxRepository outboxRepository,
            ObjectMapper objectMapper,
            NotificationProperties properties,
            MeterRegistry meterRegistry
    ) {
        this.outboxRepository = Objects.requireNonNull(outboxRepository, "TransactionalOutboxRepository must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "ObjectMapper must not be null");
        this.properties = Objects.requireNonNull(properties, "NotificationProperties must not be null");
        MeterRegistry registry = Objects.requireNonNull(meterRegistry, "MeterRegistry must not be null");
        this.enqueuedCounter = Counter.builder("claims.notifications.outbox.enqueued")
                .description("Number of claim notification events recorded into transactional_outbox")
                .register(registry);
    }

    @Override
    public boolean persistsInCurrentTransaction() {
        return true;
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
            throw new IllegalStateException("Failed to serialize outbox notification event " + normalized.eventId(), ex);
        }

        Instant now = Instant.now();
        TransactionalOutbox record = TransactionalOutbox.builder()
                .aggregateType("CLAIM")
                .aggregateId(normalized.claimId())
                .eventId(normalized.eventId())
                .eventType(normalized.type().name())
                .topic(properties.kafka().topic())
                .messageKey(normalized.claimId().toString())
                .payload(payload)
                .status(OutboxStatus.PENDING)
                .attemptCount(0)
                .maxAttempts(properties.outbox().maxAttempts())
                .nextAttemptAt(now)
                .createdAt(now)
                .build();

        outboxRepository.save(record);
        enqueuedCounter.increment();
        log.debug("Enqueued transactional outbox notification eventId={} type={} claimId={}",
                normalized.eventId(), normalized.type(), normalized.claimId());
    }
}
