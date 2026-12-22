package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.config.NotificationProperties;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationType;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.support.SendResult;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaClaimNotificationProducerTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();

    @Test
    void publishesSerializedEventKeyedByClaimIdToConfiguredTopic() {
        RecordingKafkaTemplate kafkaTemplate = new RecordingKafkaTemplate();
        NotificationProperties props = new NotificationProperties(
                NotificationProperties.Kafka.defaults(true, "claims.notifications.v1", "claims-group"),
                new NotificationProperties.Mail(false, "noreply@protectyou-insurance.local", ""),
                null,
                "http://localhost:4200",
                "finance@protectyou-insurance.local",
                "Finance"
        );
        KafkaClaimNotificationProducer producer = new KafkaClaimNotificationProducer(kafkaTemplate, objectMapper, props);

        ClaimNotificationEvent rawEvent = EmailDispatchServiceTest
                .baseEvent(ClaimNotificationType.DIRECTOR_REVIEW_REQUESTED)
                .eventId(null)
                .occurredAt(null)
                .build();

        producer.publish(rawEvent);

        assertThat(kafkaTemplate.records).hasSize(1);
        SentRecord sent = kafkaTemplate.records.getFirst();
        assertThat(sent.topic()).isEqualTo("claims.notifications.v1");
        assertThat(sent.key()).isEqualTo(rawEvent.claimId().toString());

        ClaimNotificationEvent parsed = objectMapper.readValue(sent.payload(), ClaimNotificationEvent.class);
        assertThat(parsed.eventId()).isNotNull();
        assertThat(parsed.occurredAt()).isNotNull();
        assertThat(parsed.type()).isEqualTo(ClaimNotificationType.DIRECTOR_REVIEW_REQUESTED);
        assertThat(parsed.documents()).hasSize(1);
        assertThat(parsed.documents().getFirst().fileName()).isEqualTo("police-report.pdf");
    }

    @Test
    void loggingFallbackPublisherDispatchesDirectlyThroughEmailService() {
        List<SimpleMailMessage> sentMessages = new ArrayList<>();
        NotificationProperties props = new NotificationProperties(
                NotificationProperties.Kafka.defaults(false, "claims.notifications", "claims-group"),
                new NotificationProperties.Mail(true, "noreply@protectyou-insurance.local", ""),
                null,
                "http://localhost:4200",
                "finance@protectyou-insurance.local",
                "Finance"
        );
        JavaMailSender mailSender = (JavaMailSender) Proxy.newProxyInstance(
                JavaMailSender.class.getClassLoader(),
                new Class<?>[]{JavaMailSender.class},
                (proxy, method, args) -> {
                    if ("send".equals(method.getName()) && args != null && args[0] instanceof SimpleMailMessage simple) {
                        sentMessages.add(simple);
                        return null;
                    }
                    return null;
                }
        );

        EmailDispatchService emailDispatchService = new EmailDispatchService(props, mailSender);
        LoggingClaimNotificationPublisher fallbackPublisher = new LoggingClaimNotificationPublisher(emailDispatchService);

        fallbackPublisher.publish(EmailDispatchServiceTest
                .baseEvent(ClaimNotificationType.CUSTOMER_REPAIR_IN_PROGRESS)
                .claimId(UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd"))
                .build());

        assertThat(sentMessages).hasSize(1);
        assertThat(sentMessages.getFirst().getTo()).containsExactly("customer@example.com");
        assertThat(sentMessages.getFirst().getCc()).containsExactly("adjuster@protectyou.example");
    }

    private record SentRecord(String topic, String key, String payload) {
    }

    private static final class RecordingKafkaTemplate extends KafkaTemplate<String, String> {

        private final List<SentRecord> records = new ArrayList<>();

        @SuppressWarnings("unchecked")
        private RecordingKafkaTemplate() {
            super((ProducerFactory<String, String>) Proxy.newProxyInstance(
                    ProducerFactory.class.getClassLoader(),
                    new Class<?>[]{ProducerFactory.class},
                    (proxy, method, args) -> method.getReturnType() == boolean.class ? false : null
            ));
        }

        @Override
        public CompletableFuture<SendResult<String, String>> send(String topic, String key, String data) {
            records.add(new SentRecord(topic, key, data));
            return CompletableFuture.completedFuture(null);
        }
    }
}
