package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.config.NotificationProperties;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationType;
import com.ceci.claimsworkbenchapi.notifications.entity.OutboxStatus;
import com.ceci.claimsworkbenchapi.notifications.entity.TransactionalOutbox;
import com.ceci.claimsworkbenchapi.notifications.repository.TransactionalOutboxRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.support.SendResult;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class OutboxRelayServiceTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();

    @Test
    void relaysDueRecordsOutsideDbTransactionAndMarksSent() {
        InMemoryOutboxStore store = new InMemoryOutboxStore();
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        AtomicBoolean activeTx = new AtomicBoolean(false);
        List<String> sentTopics = new ArrayList<>();

        TransactionOperations txOps = recordingTx(activeTx);
        NotificationProperties props = properties(true, 3);
        KafkaClaimNotificationProducer producer = producer(props, false, activeTx, sentTopics);
        EmailDispatchService emailService = new EmailDispatchService(props, (JavaMailSender) null);

        ClaimNotificationEvent event = EmailDispatchServiceTest
                .baseEvent(ClaimNotificationType.DIRECTOR_REVIEW_REQUESTED)
                .build();
        TransactionalOutbox record = store.seed(event, 3, Instant.parse("2026-12-22T10:00:00Z"));

        OutboxRelayService relay = new OutboxRelayService(
                store.repository(), producer, emailService, objectMapper, props, txOps, metrics
        );

        int publishedCount = relay.relayOnce(Instant.parse("2026-12-22T10:01:00Z"));

        assertThat(publishedCount).isEqualTo(1);
        assertThat(sentTopics).containsExactly("claims.notifications");
        assertThat(record.getStatus()).isEqualTo(OutboxStatus.SENT);
        assertThat(record.getAttemptCount()).isEqualTo(1);
        assertThat(record.getSentAt()).isNotNull();
        assertThat(record.getLastError()).isNull();
        assertThat(metrics.get("claims.notifications.outbox.published").counter().count()).isEqualTo(1.0d);
    }

    @Test
    void appliesExponentialBackoffAndMovesToDeadLetterAfterMaxAttempts() {
        InMemoryOutboxStore store = new InMemoryOutboxStore();
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        AtomicBoolean activeTx = new AtomicBoolean(false);

        NotificationProperties props = properties(true, 3);
        KafkaClaimNotificationProducer failingProducer = producer(props, true, activeTx, new ArrayList<>());
        EmailDispatchService emailService = new EmailDispatchService(props, (JavaMailSender) null);

        ClaimNotificationEvent event = EmailDispatchServiceTest
                .baseEvent(ClaimNotificationType.CUSTOMER_CLAIM_DENIED)
                .build();
        Instant t0 = Instant.parse("2026-12-22T10:00:00Z");
        TransactionalOutbox record = store.seed(event, 3, t0);

        OutboxRelayService relay = new OutboxRelayService(
                store.repository(), failingProducer, emailService, objectMapper, props, recordingTx(activeTx), metrics
        );

        // Attempt 1 fails -> PENDING with 5s backoff
        assertThat(relay.relayOnce(t0)).isZero();
        assertThat(record.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(record.getAttemptCount()).isEqualTo(1);
        assertThat(record.getLastError()).contains("Simulated broker down");
        assertThat(record.getNextAttemptAt()).isAfterOrEqualTo(t0.plusSeconds(5));
        assertThat(metrics.get("claims.notifications.outbox.retried").counter().count()).isEqualTo(1.0d);

        // Too early -> skipped
        assertThat(relay.relayOnce(t0.plusSeconds(1))).isZero();

        // Attempt 2 fails -> PENDING with 10s backoff
        Instant t1 = record.getNextAttemptAt().plusSeconds(1);
        relay.relayOnce(t1);
        assertThat(record.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(record.getAttemptCount()).isEqualTo(2);
        assertThat(record.getNextAttemptAt()).isAfterOrEqualTo(t1.plusSeconds(10));
        assertThat(metrics.get("claims.notifications.outbox.retried").counter().count()).isEqualTo(2.0d);

        // Attempt 3 fails (attemptCount == maxAttempts) -> DEAD_LETTER
        Instant t2 = record.getNextAttemptAt().plusSeconds(1);
        relay.relayOnce(t2);
        assertThat(record.getStatus()).isEqualTo(OutboxStatus.DEAD_LETTER);
        assertThat(record.getAttemptCount()).isEqualTo(3);
        assertThat(metrics.get("claims.notifications.outbox.dead_lettered").counter().count()).isEqualTo(1.0d);

        // Once DEAD_LETTER, future relay ticks never pick it up again
        assertThat(relay.relayOnce(t2.plusSeconds(600))).isZero();
    }

    @Test
    void dispatchesDirectlyThroughEmailServiceWhenKafkaDisabledAndComputesBackoffCapped() {
        InMemoryOutboxStore store = new InMemoryOutboxStore();
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        List<SimpleMailMessage> sentMails = new ArrayList<>();

        NotificationProperties props = properties(false, 5);
        JavaMailSender mailSender = (JavaMailSender) Proxy.newProxyInstance(
                JavaMailSender.class.getClassLoader(),
                new Class<?>[]{JavaMailSender.class},
                (proxy, method, args) -> {
                    if ("send".equals(method.getName()) && args != null && args[0] instanceof SimpleMailMessage simple) {
                        sentMails.add(simple);
                    }
                    return null;
                }
        );
        EmailDispatchService emailService = new EmailDispatchService(props, mailSender);
        TransactionalOutbox record = store.seed(
                EmailDispatchServiceTest.baseEvent(ClaimNotificationType.CUSTOMER_CLAIM_COMPLETED).build(),
                5,
                Instant.parse("2026-12-22T10:00:00Z")
        );

        OutboxRelayService relay = new OutboxRelayService(
                store.repository(), null, emailService, objectMapper, props, TransactionOperations.withoutTransaction(), metrics
        );

        assertThat(relay.relayOnce(Instant.parse("2026-12-22T10:00:05Z"))).isEqualTo(1);
        assertThat(sentMails).hasSize(1);
        assertThat(record.getStatus()).isEqualTo(OutboxStatus.SENT);

        assertThat(OutboxRelayService.computeBackoff(1, 5_000L, 60_000L)).isEqualTo(Duration.ofSeconds(5));
        assertThat(OutboxRelayService.computeBackoff(3, 5_000L, 60_000L)).isEqualTo(Duration.ofSeconds(20));
        assertThat(OutboxRelayService.computeBackoff(10, 5_000L, 60_000L)).isEqualTo(Duration.ofSeconds(60));
    }

    private KafkaClaimNotificationProducer producer(
            NotificationProperties props,
            boolean shouldFail,
            AtomicBoolean activeTx,
            List<String> sentTopics
    ) {
        @SuppressWarnings("unchecked")
        ProducerFactory<String, String> pf = (ProducerFactory<String, String>) Proxy.newProxyInstance(
                ProducerFactory.class.getClassLoader(),
                new Class<?>[]{ProducerFactory.class},
                (proxy, method, args) -> method.getReturnType() == boolean.class ? false : null
        );
        KafkaTemplate<String, String> template = new KafkaTemplate<>(pf) {
            @Override
            public CompletableFuture<SendResult<String, String>> send(String topic, String key, String data) {
                assertThat(activeTx.get()).isFalse();
                if (shouldFail) {
                    return CompletableFuture.failedFuture(new IllegalStateException("Simulated broker down"));
                }
                sentTopics.add(topic);
                return CompletableFuture.completedFuture(null);
            }
        };
        return new KafkaClaimNotificationProducer(template, objectMapper, props);
    }

    private static TransactionOperations recordingTx(AtomicBoolean activeTx) {
        return new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                activeTx.set(true);
                try {
                    return action.doInTransaction(new SimpleTransactionStatus());
                } finally {
                    activeTx.set(false);
                }
            }
        };
    }

    private static NotificationProperties properties(boolean kafkaEnabled, int maxAttempts) {
        return new NotificationProperties(
                NotificationProperties.Kafka.defaults(kafkaEnabled, "claims.notifications", "claims-group"),
                new NotificationProperties.Mail(!kafkaEnabled, "noreply@protectyou-insurance.local", ""),
                new NotificationProperties.Outbox(true, false, 10, maxAttempts, 5_000L, 300_000L, 5_000L, 30_000L),
                "http://localhost:4200",
                "finance@protectyou-insurance.local",
                "Finance"
        );
    }

    private final class InMemoryOutboxStore {
        private final Map<UUID, TransactionalOutbox> rows = new LinkedHashMap<>();

        TransactionalOutbox seed(ClaimNotificationEvent event, int maxAttempts, Instant nextAttemptAt) {
            TransactionalOutbox row = TransactionalOutbox.builder()
                    .id(UUID.randomUUID())
                    .aggregateType("CLAIM")
                    .aggregateId(event.claimId())
                    .eventId(event.eventId() != null ? event.eventId() : UUID.randomUUID())
                    .eventType(event.type().name())
                    .topic("claims.notifications")
                    .messageKey(event.claimId().toString())
                    .payload(objectMapper.writeValueAsString(event))
                    .status(OutboxStatus.PENDING)
                    .attemptCount(0)
                    .maxAttempts(maxAttempts)
                    .nextAttemptAt(nextAttemptAt)
                    .createdAt(nextAttemptAt)
                    .build();
            rows.put(row.getId(), row);
            return row;
        }

        TransactionalOutboxRepository repository() {
            return (TransactionalOutboxRepository) Proxy.newProxyInstance(
                    TransactionalOutboxRepository.class.getClassLoader(),
                    new Class<?>[]{TransactionalOutboxRepository.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "findDueForUpdate" -> {
                            Instant now = (Instant) args[0];
                            int batchSize = (int) args[1];
                            yield rows.values().stream()
                                    .filter(r -> r.getStatus() == OutboxStatus.PENDING || r.getStatus() == OutboxStatus.IN_PROGRESS)
                                    .filter(r -> !r.getNextAttemptAt().isAfter(now))
                                    .sorted(Comparator.comparing(TransactionalOutbox::getNextAttemptAt))
                                    .limit(batchSize)
                                    .toList();
                        }
                        case "saveAllAndFlush" -> {
                            @SuppressWarnings("unchecked")
                            Iterable<TransactionalOutbox> items = (Iterable<TransactionalOutbox>) args[0];
                            List<TransactionalOutbox> list = new ArrayList<>();
                            for (TransactionalOutbox item : items) {
                                rows.put(item.getId(), item);
                                list.add(item);
                            }
                            yield list;
                        }
                        case "saveAndFlush", "save" -> {
                            TransactionalOutbox item = (TransactionalOutbox) args[0];
                            rows.put(item.getId(), item);
                            yield item;
                        }
                        default -> throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                    }
            );
        }
    }
}
