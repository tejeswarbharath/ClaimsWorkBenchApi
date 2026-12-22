package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.config.NotificationProperties;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationType;
import com.ceci.claimsworkbenchapi.notifications.entity.ProcessedEvent;
import com.ceci.claimsworkbenchapi.notifications.repository.ProcessedEventRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClaimNotificationConsumerTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();

    @Test
    void consumesSerializedEventOutsideDbTransactionRecordsProcessedEventAndSkipsDuplicates() {
        List<SimpleMailMessage> sentMessages = new ArrayList<>();
        InMemoryProcessedEventStore store = new InMemoryProcessedEventStore();
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        AtomicBoolean activeTx = new AtomicBoolean(false);
        AtomicBoolean sawActiveTxDuringSend = new AtomicBoolean(false);

        JavaMailSender mailSender = (JavaMailSender) Proxy.newProxyInstance(
                JavaMailSender.class.getClassLoader(),
                new Class<?>[]{JavaMailSender.class},
                (proxy, method, args) -> {
                    if ("send".equals(method.getName()) && args != null && args[0] instanceof SimpleMailMessage simple) {
                        sawActiveTxDuringSend.set(activeTx.get());
                        sentMessages.add(simple);
                    }
                    return null;
                }
        );

        NotificationProperties props = properties(true);
        ClaimNotificationConsumer consumer = new ClaimNotificationConsumer(
                store.repository(),
                new EmailDispatchService(props, mailSender),
                objectMapper,
                props,
                recordingTx(activeTx),
                metrics
        );

        ClaimNotificationEvent event = EmailDispatchServiceTest
                .baseEvent(ClaimNotificationType.CUSTOMER_REPAIR_IN_PROGRESS)
                .build();
        String json = objectMapper.writeValueAsString(event);

        // First delivery -> sends email outside DB tx and persists ProcessedEvent
        consumer.onMessage(json);
        // Duplicate delivery -> skipped cleanly without sending email again
        consumer.onMessage(json);

        assertThat(sentMessages).hasSize(1);
        assertThat(sawActiveTxDuringSend.get()).isFalse();
        SimpleMailMessage mail = sentMessages.getFirst();
        assertThat(mail.getTo()).containsExactly("customer@example.com");
        assertThat(mail.getCc()).containsExactly("adjuster@protectyou.example");
        assertThat(mail.getText()).contains("Apex Auto Body").contains("742 Garage Way, Austin, TX 78701");

        assertThat(store.events).hasSize(1);
        ProcessedEvent recorded = store.events.get(event.eventId());
        assertThat(recorded.getEventType()).isEqualTo("CUSTOMER_REPAIR_IN_PROGRESS");
        assertThat(recorded.getClaimId()).isEqualTo(event.claimId());
        assertThat(recorded.getConsumerGroup()).isEqualTo("claims-group");
        assertThat(recorded.getProcessedAt()).isNotNull();

        assertThat(metrics.get("claims.notifications.consumer.processed").counter().count()).isEqualTo(1.0d);
        assertThat(metrics.get("claims.notifications.consumer.duplicates_skipped").counter().count()).isEqualTo(1.0d);
    }

    @Test
    void doesNotRecordProcessedEventWhenEmailDispatchFailsAllowingKafkaRetry() {
        InMemoryProcessedEventStore store = new InMemoryProcessedEventStore();
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        AtomicBoolean failFirstSend = new AtomicBoolean(true);
        List<SimpleMailMessage> sentMessages = new ArrayList<>();

        JavaMailSender mailSender = (JavaMailSender) Proxy.newProxyInstance(
                JavaMailSender.class.getClassLoader(),
                new Class<?>[]{JavaMailSender.class},
                (proxy, method, args) -> {
                    if ("send".equals(method.getName()) && args != null && args[0] instanceof SimpleMailMessage simple) {
                        if (failFirstSend.compareAndSet(true, false)) {
                            throw new MailSendException("Mailpit temporarily unreachable");
                        }
                        sentMessages.add(simple);
                    }
                    return null;
                }
        );

        NotificationProperties props = properties(true);
        ClaimNotificationConsumer consumer = new ClaimNotificationConsumer(
                store.repository(),
                new EmailDispatchService(props, mailSender),
                objectMapper,
                props,
                TransactionOperations.withoutTransaction(),
                metrics
        );

        ClaimNotificationEvent event = EmailDispatchServiceTest
                .baseEvent(ClaimNotificationType.CUSTOMER_CLAIM_DENIED)
                .denialReason("Finance rejected the claim: Exceeds policy coverage ceiling")
                .actionComment("Exceeds policy coverage ceiling")
                .build();
        String json = objectMapper.writeValueAsString(event);

        // First attempt throws; ProcessedEvent must NOT be persisted so Kafka retries cleanly
        assertThatThrownBy(() -> consumer.onMessage(json))
                .isInstanceOf(MailSendException.class);
        assertThat(store.events).isEmpty();

        // Retry succeeds and persists ProcessedEvent
        consumer.onMessage(json);
        assertThat(sentMessages).hasSize(1);
        assertThat(sentMessages.getFirst().getText())
                .contains("Finance rejected the claim: Exceeds policy coverage ceiling")
                .contains("Reviewer Note: Exceeds policy coverage ceiling");
        assertThat(store.events).containsKey(event.eventId());
        assertThat(metrics.get("claims.notifications.consumer.processed").counter().count()).isEqualTo(1.0d);
    }

    @Test
    void handlesConcurrentDuplicateInsertConflictCleanly() {
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        List<SimpleMailMessage> sentMessages = new ArrayList<>();
        ProcessedEventRepository racingRepo = (ProcessedEventRepository) Proxy.newProxyInstance(
                ProcessedEventRepository.class.getClassLoader(),
                new Class<?>[]{ProcessedEventRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "existsById" -> false;
                    case "saveAndFlush" -> throw new DataIntegrityViolationException("duplicate key processed_events_pkey");
                    default -> throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                }
        );

        JavaMailSender mailSender = (JavaMailSender) Proxy.newProxyInstance(
                JavaMailSender.class.getClassLoader(),
                new Class<?>[]{JavaMailSender.class},
                (proxy, method, args) -> {
                    if ("send".equals(method.getName()) && args != null && args[0] instanceof SimpleMailMessage simple) {
                        sentMessages.add(simple);
                    }
                    return null;
                }
        );

        NotificationProperties props = properties(true);
        ClaimNotificationConsumer consumer = new ClaimNotificationConsumer(
                racingRepo,
                new EmailDispatchService(props, mailSender),
                objectMapper,
                props,
                TransactionOperations.withoutTransaction(),
                metrics
        );

        String json = objectMapper.writeValueAsString(
                EmailDispatchServiceTest.baseEvent(ClaimNotificationType.DIRECTOR_REVIEW_REQUESTED).build()
        );

        consumer.onMessage(json);

        assertThat(sentMessages).hasSize(1);
        assertThat(metrics.get("claims.notifications.consumer.duplicates_skipped").counter().count()).isEqualTo(1.0d);
        assertThat(metrics.get("claims.notifications.consumer.processed").counter().count()).isZero();
    }

    @Test
    void rejectsBlankMalformedOrMissingEventIdPayloadsAsNonRetryable() {
        InMemoryProcessedEventStore store = new InMemoryProcessedEventStore();
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        NotificationProperties props = properties(false);
        ClaimNotificationConsumer consumer = new ClaimNotificationConsumer(
                store.repository(),
                new EmailDispatchService(props, (JavaMailSender) null),
                objectMapper,
                props,
                TransactionOperations.withoutTransaction(),
                metrics
        );

        assertThatThrownBy(() -> consumer.onMessage("   "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> consumer.onMessage("{not-valid-json"))
                .isInstanceOf(InvalidNotificationPayloadException.class)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Invalid Kafka claim notification payload");

        String missingEventIdJson = objectMapper.writeValueAsString(
                EmailDispatchServiceTest.baseEvent(ClaimNotificationType.DIRECTOR_REVIEW_REQUESTED)
                        .eventId(null)
                        .build()
        );
        assertThatThrownBy(() -> consumer.onMessage(missingEventIdJson))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(store.events).isEmpty();
    }

    private static NotificationProperties properties(boolean mailEnabled) {
        return new NotificationProperties(
                NotificationProperties.Kafka.defaults(true, "claims.notifications", "claims-group"),
                new NotificationProperties.Mail(mailEnabled, "noreply@protectyou-insurance.local", ""),
                null,
                "http://localhost:4200",
                "finance@protectyou-insurance.local",
                "ProtectYou Finance Team"
        );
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

    private static final class InMemoryProcessedEventStore {
        private final Map<UUID, ProcessedEvent> events = new LinkedHashMap<>();

        ProcessedEventRepository repository() {
            return (ProcessedEventRepository) Proxy.newProxyInstance(
                    ProcessedEventRepository.class.getClassLoader(),
                    new Class<?>[]{ProcessedEventRepository.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "existsById", "existsByEventId" -> events.containsKey((UUID) args[0]);
                        case "saveAndFlush", "save" -> {
                            ProcessedEvent entity = (ProcessedEvent) args[0];
                            events.put(entity.getEventId(), entity);
                            yield entity;
                        }
                        default -> throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                    }
            );
        }
    }
}
