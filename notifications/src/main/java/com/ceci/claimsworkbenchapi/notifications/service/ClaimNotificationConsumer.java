package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.config.NotificationProperties;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import com.ceci.claimsworkbenchapi.notifications.entity.ProcessedEvent;
import com.ceci.claimsworkbenchapi.notifications.repository.ProcessedEventRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Slf4j
@Component
@ConditionalOnProperty(name = "app.notifications.kafka.enabled", havingValue = "true")
public class ClaimNotificationConsumer {

    private final ProcessedEventRepository processedEventRepository;
    private final EmailDispatchService emailDispatchService;
    private final ObjectMapper objectMapper;
    private final NotificationProperties properties;
    private final TransactionOperations transactionOperations;
    private final Counter processedCounter;
    private final Counter duplicateSkippedCounter;

    @Autowired
    public ClaimNotificationConsumer(
            ProcessedEventRepository processedEventRepository,
            EmailDispatchService emailDispatchService,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            NotificationProperties properties,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider,
            ObjectProvider<MeterRegistry> meterRegistryProvider
    ) {
        this(
                processedEventRepository,
                emailDispatchService,
                objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().findAndAddModules().build()),
                properties,
                createTransactionOperations(transactionManagerProvider.getIfAvailable()),
                meterRegistryProvider.getIfAvailable(SimpleMeterRegistry::new)
        );
    }

    public ClaimNotificationConsumer(
            ProcessedEventRepository processedEventRepository,
            EmailDispatchService emailDispatchService,
            ObjectMapper objectMapper,
            NotificationProperties properties,
            TransactionOperations transactionOperations,
            MeterRegistry meterRegistry
    ) {
        this.processedEventRepository = Objects.requireNonNull(
                processedEventRepository,
                "ProcessedEventRepository must not be null"
        );
        this.emailDispatchService = Objects.requireNonNull(
                emailDispatchService,
                "EmailDispatchService must not be null"
        );
        this.objectMapper = Objects.requireNonNull(objectMapper, "ObjectMapper must not be null");
        this.properties = Objects.requireNonNull(properties, "NotificationProperties must not be null");
        this.transactionOperations = Objects.requireNonNull(
                transactionOperations,
                "TransactionOperations must not be null"
        );
        MeterRegistry registry = Objects.requireNonNull(meterRegistry, "MeterRegistry must not be null");

        this.processedCounter = Counter.builder("claims.notifications.consumer.processed")
                .description("Claim notification events processed by the Kafka consumer")
                .register(registry);
        this.duplicateSkippedCounter = Counter.builder("claims.notifications.consumer.duplicates_skipped")
                .description("Duplicate claim notification events skipped by idempotency check")
                .register(registry);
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
            throw new InvalidNotificationPayloadException("Invalid Kafka claim notification payload", ex);
        }

        UUID eventId = event.eventId();
        if (eventId == null || event.type() == null) {
            throw new IllegalArgumentException("Kafka claim notification payload is missing eventId or type");
        }

        // Fast PK deduplication check in a short transaction before external mail dispatch
        boolean alreadyProcessed = Boolean.TRUE.equals(transactionOperations.execute(status ->
                processedEventRepository.existsById(eventId)
        ));
        if (alreadyProcessed) {
            duplicateSkippedCounter.increment();
            log.info("Skipping duplicate Kafka {} notification event {} for claim {}",
                    event.type(), eventId, event.claimId());
            return;
        }

        log.info("Consumed Kafka {} notification event {} for claim {}",
                event.type(), eventId, event.claimId());
        // Keep external SMTP dispatch completely outside DB transaction locks
        emailDispatchService.dispatch(event);

        try {
            transactionOperations.executeWithoutResult(status ->
                    processedEventRepository.saveAndFlush(
                            ProcessedEvent.builder()
                                    .eventId(eventId)
                                    .eventType(event.type().name())
                                    .claimId(event.claimId())
                                    .consumerGroup(properties.kafka().consumerGroupId())
                                    .processedAt(Instant.now())
                                    .build()
                    )
            );
            processedCounter.increment();
        } catch (DataIntegrityViolationException ex) {
            duplicateSkippedCounter.increment();
            log.info("Concurrent consumer already persisted ProcessedEvent {} ({})", eventId, event.type());
        }
    }

    private static TransactionOperations createTransactionOperations(PlatformTransactionManager transactionManager) {
        return transactionManager == null
                ? TransactionOperations.withoutTransaction()
                : new TransactionTemplate(transactionManager);
    }
}
