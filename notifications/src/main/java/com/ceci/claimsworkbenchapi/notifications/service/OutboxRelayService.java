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
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

@Slf4j
@Service
@ConditionalOnProperty(name = "app.notifications.outbox.enabled", havingValue = "true")
public class OutboxRelayService {

    private static final int MAX_ERROR_LENGTH = 2000;

    private final TransactionalOutboxRepository outboxRepository;
    private final KafkaClaimNotificationProducer kafkaProducer;
    private final EmailDispatchService emailDispatchService;
    private final ObjectMapper objectMapper;
    private final NotificationProperties properties;
    private final TransactionOperations transactionOperations;
    private final Counter publishedCounter;
    private final Counter retriedCounter;
    private final Counter deadLetterCounter;

    @Autowired
    public OutboxRelayService(
            TransactionalOutboxRepository outboxRepository,
            ObjectProvider<KafkaClaimNotificationProducer> kafkaProducerProvider,
            EmailDispatchService emailDispatchService,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            NotificationProperties properties,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider,
            ObjectProvider<MeterRegistry> meterRegistryProvider
    ) {
        this(
                outboxRepository,
                kafkaProducerProvider.getIfAvailable(),
                emailDispatchService,
                objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().findAndAddModules().build()),
                properties,
                createTransactionOperations(transactionManagerProvider.getIfAvailable()),
                meterRegistryProvider.getIfAvailable(SimpleMeterRegistry::new)
        );
    }

    public OutboxRelayService(
            TransactionalOutboxRepository outboxRepository,
            KafkaClaimNotificationProducer kafkaProducer,
            EmailDispatchService emailDispatchService,
            ObjectMapper objectMapper,
            NotificationProperties properties,
            TransactionOperations transactionOperations,
            MeterRegistry meterRegistry
    ) {
        this.outboxRepository = Objects.requireNonNull(outboxRepository);
        this.kafkaProducer = kafkaProducer;
        this.emailDispatchService = Objects.requireNonNull(emailDispatchService);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.properties = Objects.requireNonNull(properties);
        this.transactionOperations = Objects.requireNonNull(transactionOperations);
        MeterRegistry registry = Objects.requireNonNull(meterRegistry);

        this.publishedCounter = Counter.builder("claims.notifications.outbox.published")
                .description("Outbox notification events successfully relayed")
                .register(registry);
        this.retriedCounter = Counter.builder("claims.notifications.outbox.retried")
                .description("Outbox notification relay failures scheduled for retry")
                .register(registry);
        this.deadLetterCounter = Counter.builder("claims.notifications.outbox.dead_lettered")
                .description("Outbox notification events moved to DEAD_LETTER")
                .register(registry);
    }

    @Scheduled(fixedDelayString = "${app.notifications.outbox.poll-interval-ms:5000}")
    public void scheduledRelay() {
        relayOnce(Instant.now());
    }

    public int relayOnce(Instant now) {
        List<TransactionalOutbox> claimed = claimDueBatch(now);
        if (claimed == null || claimed.isEmpty()) {
            return 0;
        }

        int published = 0;
        for (TransactionalOutbox record : claimed) {
            try {
                dispatchExternal(record);
                markSent(record, now);
                published++;
            } catch (RuntimeException ex) {
                handleFailure(record, ex, now);
            }
        }
        return published;
    }

    private List<TransactionalOutbox> claimDueBatch(Instant now) {
        int batchSize = properties.outbox().batchSize();
        long leaseDurationMs = properties.outbox().leaseDurationMs();

        return transactionOperations.execute(status -> {
            List<TransactionalOutbox> dueRecords = outboxRepository.findDueForUpdate(now, batchSize);
            if (dueRecords == null || dueRecords.isEmpty()) {
                return List.of();
            }

            Instant leaseUntil = now.plusMillis(leaseDurationMs);
            for (TransactionalOutbox record : dueRecords) {
                record.setStatus(OutboxStatus.IN_PROGRESS);
                record.setAttemptCount(record.getAttemptCount() + 1);
                record.setNextAttemptAt(leaseUntil);
            }
            return outboxRepository.saveAllAndFlush(dueRecords);
        });
    }

    private void dispatchExternal(TransactionalOutbox record) {
        if (kafkaProducer != null && properties.kafka().enabled()) {
            kafkaProducer.publishRawAndWait(
                    record.getTopic(),
                    record.getMessageKey(),
                    record.getPayload(),
                    Duration.ofMillis(properties.outbox().sendTimeoutMs())
            );
            return;
        }

        ClaimNotificationEvent event = objectMapper.readValue(record.getPayload(), ClaimNotificationEvent.class);
        emailDispatchService.dispatch(event);
    }

    private void markSent(TransactionalOutbox record, Instant sentAt) {
        transactionOperations.executeWithoutResult(status -> {
            record.setStatus(OutboxStatus.SENT);
            record.setSentAt(sentAt);
            record.setLastError(null);
            outboxRepository.saveAndFlush(record);
        });
        publishedCounter.increment();
    }

    private void handleFailure(TransactionalOutbox record, RuntimeException ex, Instant now) {
        String errorSummary = truncateError(ex);
        boolean deadLetter = record.getAttemptCount() >= record.getMaxAttempts();

        transactionOperations.executeWithoutResult(status -> {
            record.setLastError(errorSummary);
            if (deadLetter) {
                record.setStatus(OutboxStatus.DEAD_LETTER);
            } else {
                Duration backoff = computeBackoff(
                        record.getAttemptCount(),
                        properties.outbox().initialBackoffMs(),
                        properties.outbox().maxBackoffMs()
                );
                record.setStatus(OutboxStatus.PENDING);
                record.setNextAttemptAt(now.plus(backoff));
            }
            outboxRepository.saveAndFlush(record);
        });

        if (deadLetter) {
            deadLetterCounter.increment();
            log.error("Outbox eventId={} type={} exhausted {} attempts; moved to DEAD_LETTER. error={}",
                    record.getEventId(), record.getEventType(), record.getAttemptCount(), errorSummary);
        } else {
            retriedCounter.increment();
            log.warn("Outbox eventId={} type={} attempt {}/{} failed; scheduled retry at {}. error={}",
                    record.getEventId(),
                    record.getEventType(),
                    record.getAttemptCount(),
                    record.getMaxAttempts(),
                    record.getNextAttemptAt(),
                    errorSummary);
        }
    }

    static Duration computeBackoff(int attemptCount, long initialBackoffMs, long maxBackoffMs) {
        int exponent = Math.min(Math.max(attemptCount - 1, 0), 20);
        long factor = 1L << exponent;
        long delayMs;
        try {
            delayMs = Math.multiplyExact(initialBackoffMs, factor);
        } catch (ArithmeticException overflow) {
            delayMs = maxBackoffMs;
        }
        return Duration.ofMillis(Math.min(Math.max(delayMs, initialBackoffMs), maxBackoffMs));
    }

    private static String truncateError(Throwable ex) {
        StringBuilder builder = new StringBuilder();
        Throwable current = ex;
        while (current != null) {
            if (!builder.isEmpty()) {
                builder.append(" <- ");
            }
            String msg = current.getMessage();
            builder.append(current.getClass().getSimpleName());
            if (msg != null && !msg.isBlank()) {
                builder.append(": ").append(msg);
            }
            current = current.getCause();
        }
        String combined = builder.toString();
        return combined.length() <= MAX_ERROR_LENGTH
                ? combined
                : combined.substring(0, MAX_ERROR_LENGTH);
    }

    private static TransactionOperations createTransactionOperations(PlatformTransactionManager transactionManager) {
        return transactionManager == null
                ? TransactionOperations.withoutTransaction()
                : new TransactionTemplate(transactionManager);
    }
}
