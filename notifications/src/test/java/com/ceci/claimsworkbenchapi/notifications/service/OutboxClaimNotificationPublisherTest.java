package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.config.NotificationProperties;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationType;
import com.ceci.claimsworkbenchapi.notifications.entity.OutboxStatus;
import com.ceci.claimsworkbenchapi.notifications.entity.TransactionalOutbox;
import com.ceci.claimsworkbenchapi.notifications.repository.TransactionalOutboxRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class OutboxClaimNotificationPublisherTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();

    @Test
    void enqueuesPendingTransactionalOutboxRowAndIncrementsMetric() {
        List<TransactionalOutbox> saved = new ArrayList<>();
        TransactionalOutboxRepository repo = (TransactionalOutboxRepository) Proxy.newProxyInstance(
                TransactionalOutboxRepository.class.getClassLoader(),
                new Class<?>[]{TransactionalOutboxRepository.class},
                (proxy, method, args) -> {
                    if ("save".equals(method.getName())) {
                        TransactionalOutbox item = (TransactionalOutbox) args[0];
                        item.setId(UUID.randomUUID());
                        saved.add(item);
                        return item;
                    }
                    throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                }
        );

        NotificationProperties props = new NotificationProperties(
                NotificationProperties.Kafka.defaults(true, "claims.notifications", "claims-group"),
                new NotificationProperties.Mail(false, "noreply@protectyou-insurance.local", ""),
                new NotificationProperties.Outbox(true, true, 25, 5, 5_000L, 300_000L, 5_000L, 30_000L),
                "http://localhost:4200",
                "finance@protectyou-insurance.local",
                "Finance"
        );
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        OutboxClaimNotificationPublisher publisher = new OutboxClaimNotificationPublisher(
                repo, objectMapper, props, meterRegistry
        );

        assertThat(publisher.persistsInCurrentTransaction()).isTrue();

        ClaimNotificationEvent event = EmailDispatchServiceTest
                .baseEvent(ClaimNotificationType.FINANCE_REVIEW_REQUESTED)
                .eventId(null)
                .occurredAt(null)
                .build();
        publisher.publish(event);

        assertThat(saved).hasSize(1);
        TransactionalOutbox outbox = saved.getFirst();
        assertThat(outbox.getAggregateType()).isEqualTo("CLAIM");
        assertThat(outbox.getAggregateId()).isEqualTo(event.claimId());
        assertThat(outbox.getEventId()).isNotNull();
        assertThat(outbox.getEventType()).isEqualTo("FINANCE_REVIEW_REQUESTED");
        assertThat(outbox.getTopic()).isEqualTo("claims.notifications");
        assertThat(outbox.getMessageKey()).isEqualTo(event.claimId().toString());
        assertThat(outbox.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(outbox.getAttemptCount()).isZero();
        assertThat(outbox.getMaxAttempts()).isEqualTo(5);

        ClaimNotificationEvent parsed = objectMapper.readValue(outbox.getPayload(), ClaimNotificationEvent.class);
        assertThat(parsed.type()).isEqualTo(ClaimNotificationType.FINANCE_REVIEW_REQUESTED);
        assertThat(meterRegistry.get("claims.notifications.outbox.enqueued").counter().count()).isEqualTo(1.0d);
    }
}
