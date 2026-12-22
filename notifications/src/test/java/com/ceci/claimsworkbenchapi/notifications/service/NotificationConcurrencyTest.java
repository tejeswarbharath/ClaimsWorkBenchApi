package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.config.NotificationProperties;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationType;
import com.ceci.claimsworkbenchapi.notifications.entity.OutboxStatus;
import com.ceci.claimsworkbenchapi.notifications.entity.ProcessedEvent;
import com.ceci.claimsworkbenchapi.notifications.entity.TransactionalOutbox;
import com.ceci.claimsworkbenchapi.notifications.repository.ProcessedEventRepository;
import com.ceci.claimsworkbenchapi.notifications.repository.TransactionalOutboxRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationConcurrencyTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();

    @Test
    void concurrentOutboxRelaysClaimDisjointBatchesWithoutDuplicateKafkaDispatch() throws Exception {
        int totalEvents = 20;
        ConcurrentOutboxStore store = new ConcurrentOutboxStore();
        Instant t0 = Instant.parse("2026-12-22T10:00:00Z");
        for (int i = 0; i < totalEvents; i++) {
            ClaimNotificationEvent event = EmailDispatchServiceTest
                    .baseEvent(ClaimNotificationType.DIRECTOR_REVIEW_REQUESTED)
                    .eventId(UUID.randomUUID())
                    .build();
            store.seed(event, t0);
        }

        Set<UUID> dispatchedEventIds = ConcurrentHashMap.newKeySet();
        AtomicInteger totalKafkaSends = new AtomicInteger(0);
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        NotificationProperties props = properties();

        @SuppressWarnings("unchecked")
        ProducerFactory<String, String> pf = (ProducerFactory<String, String>) Proxy.newProxyInstance(
                ProducerFactory.class.getClassLoader(),
                new Class<?>[]{ProducerFactory.class},
                (proxy, method, args) -> method.getReturnType() == boolean.class ? false : null
        );
        KafkaTemplate<String, String> kafkaTemplate = new KafkaTemplate<>(pf) {
            @Override
            public CompletableFuture<SendResult<String, String>> send(String topic, String key, String payload) {
                ClaimNotificationEvent parsed = objectMapper.readValue(payload, ClaimNotificationEvent.class);
                dispatchedEventIds.add(parsed.eventId());
                totalKafkaSends.incrementAndGet();
                return CompletableFuture.completedFuture(null);
            }
        };

        OutboxRelayService relay = new OutboxRelayService(
                store.repository(),
                new KafkaClaimNotificationProducer(kafkaTemplate, objectMapper, props),
                new EmailDispatchService(props, (JavaMailSender) null),
                objectMapper,
                props,
                store.skipLockedTx(),
                metrics
        );

        int workers = 4;
        CountDownLatch ready = new CountDownLatch(workers);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger publishedSum = new AtomicInteger(0);
        List<Throwable> errors = new CopyOnWriteArrayList<>();

        ExecutorService pool = Executors.newFixedThreadPool(workers);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int w = 0; w < workers; w++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    try {
                        while (true) {
                            int count = relay.relayOnce(t0.plusSeconds(1));
                            if (count == 0) {
                                break;
                            }
                            publishedSum.addAndGet(count);
                        }
                    } catch (Throwable t) {
                        errors.add(t);
                    }
                    return null;
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> f : futures) {
                f.get(10, TimeUnit.SECONDS);
            }

            assertThat(errors).isEmpty();
            assertThat(publishedSum.get()).isEqualTo(totalEvents);
            assertThat(totalKafkaSends.get()).isEqualTo(totalEvents);
            assertThat(dispatchedEventIds).hasSize(totalEvents);
            assertThat(store.sentCount()).isEqualTo(totalEvents);
            assertThat(metrics.get("claims.notifications.outbox.published").counter().count())
                    .isEqualTo((double) totalEvents);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentDuplicateKafkaDeliveriesHandlePkRaceCleanlyAndSkipRedeliveries() throws Exception {
        Map<UUID, ProcessedEvent> processedRows = new ConcurrentHashMap<>();
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        AtomicInteger sentEmailCount = new AtomicInteger(0);

        ProcessedEventRepository repo = (ProcessedEventRepository) Proxy.newProxyInstance(
                ProcessedEventRepository.class.getClassLoader(),
                new Class<?>[]{ProcessedEventRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "existsById", "existsByEventId" -> processedRows.containsKey((UUID) args[0]);
                    case "saveAndFlush", "save" -> {
                        ProcessedEvent item = (ProcessedEvent) args[0];
                        ProcessedEvent existing = processedRows.putIfAbsent(item.getEventId(), item);
                        if (existing != null) {
                            throw new DataIntegrityViolationException("duplicate key value violates unique constraint");
                        }
                        yield item;
                    }
                    default -> throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                }
        );

        JavaMailSender mailSender = (JavaMailSender) Proxy.newProxyInstance(
                JavaMailSender.class.getClassLoader(),
                new Class<?>[]{JavaMailSender.class},
                (proxy, method, args) -> {
                    if ("send".equals(method.getName()) && args != null && args[0] instanceof SimpleMailMessage) {
                        sentEmailCount.incrementAndGet();
                    }
                    return null;
                }
        );

        NotificationProperties props = properties();
        ClaimNotificationConsumer consumer = new ClaimNotificationConsumer(
                repo,
                new EmailDispatchService(props, mailSender),
                objectMapper,
                props,
                TransactionOperations.withoutTransaction(),
                metrics
        );

        ClaimNotificationEvent event = EmailDispatchServiceTest
                .baseEvent(ClaimNotificationType.FINANCE_REVIEW_REQUESTED)
                .eventId(UUID.randomUUID())
                .build();
        String json = objectMapper.writeValueAsString(event);

        int threads = 6;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Throwable> errors = new CopyOnWriteArrayList<>();

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    try {
                        consumer.onMessage(json);
                    } catch (Throwable t) {
                        errors.add(t);
                    }
                    return null;
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> f : futures) {
                f.get(10, TimeUnit.SECONDS);
            }

            assertThat(errors).isEmpty();
            assertThat(processedRows).hasSize(1);
            assertThat(metrics.get("claims.notifications.consumer.processed").counter().count()).isEqualTo(1.0d);
            assertThat(metrics.get("claims.notifications.consumer.duplicates_skipped").counter().count())
                    .isEqualTo((double) (threads - 1));

            // Subsequent redeliveries are skipped before touching JavaMailSender
            int countBeforeRedelivery = sentEmailCount.get();
            consumer.onMessage(json);
            consumer.onMessage(json);
            assertThat(sentEmailCount.get()).isEqualTo(countBeforeRedelivery);
            assertThat(metrics.get("claims.notifications.consumer.duplicates_skipped").counter().count())
                    .isEqualTo((double) (threads + 1));
        } finally {
            pool.shutdownNow();
        }
    }

    private static NotificationProperties properties() {
        return new NotificationProperties(
                NotificationProperties.Kafka.defaults(true, "claims.notifications", "claims-group"),
                new NotificationProperties.Mail(true, "noreply@protectyou-insurance.local", ""),
                new NotificationProperties.Outbox(true, false, 5, 5, 5_000L, 300_000L, 5_000L, 30_000L),
                "http://localhost:4200",
                "finance@protectyou-insurance.local",
                "Finance"
        );
    }

    private final class ConcurrentOutboxStore {
        private final Map<UUID, TransactionalOutbox> rows = new ConcurrentHashMap<>();
        private final ReentrantLock lock = new ReentrantLock();

        void seed(ClaimNotificationEvent event, Instant nextAttemptAt) {
            TransactionalOutbox row = TransactionalOutbox.builder()
                    .id(UUID.randomUUID())
                    .aggregateType("CLAIM")
                    .aggregateId(event.claimId())
                    .eventId(event.eventId())
                    .eventType(event.type().name())
                    .topic("claims.notifications")
                    .messageKey(event.claimId().toString())
                    .payload(objectMapper.writeValueAsString(event))
                    .status(OutboxStatus.PENDING)
                    .attemptCount(0)
                    .maxAttempts(5)
                    .nextAttemptAt(nextAttemptAt)
                    .createdAt(nextAttemptAt)
                    .build();
            rows.put(row.getId(), row);
        }

        long sentCount() {
            return rows.values().stream().filter(r -> r.getStatus() == OutboxStatus.SENT).count();
        }

        TransactionOperations skipLockedTx() {
            return new TransactionOperations() {
                @Override
                public <T> T execute(TransactionCallback<T> action) {
                    lock.lock();
                    try {
                        return action.doInTransaction(new SimpleTransactionStatus());
                    } finally {
                        lock.unlock();
                    }
                }
            };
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
                            List<TransactionalOutbox> result = new ArrayList<>();
                            for (TransactionalOutbox item : items) {
                                rows.put(item.getId(), item);
                                result.add(item);
                            }
                            yield result;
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
