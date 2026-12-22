package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.config.NotificationProperties;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationType;
import org.junit.jupiter.api.Test;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClaimNotificationConsumerTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();

    @Test
    void consumesSerializedEventAndDispatchesMailWithCcAdjuster() {
        List<SimpleMailMessage> sentMessages = new ArrayList<>();
        EmailDispatchService emailService = new EmailDispatchService(
                new NotificationProperties(
                        new NotificationProperties.Kafka(true, "claims.notifications", "claims-group"),
                        new NotificationProperties.Mail(true, "noreply@protectyou-insurance.local", ""),
                        null,
                        "http://localhost:4200",
                        "finance@protectyou-insurance.local",
                        "ProtectYou Finance Team"
                ),
                (JavaMailSender) Proxy.newProxyInstance(
                        JavaMailSender.class.getClassLoader(),
                        new Class<?>[]{JavaMailSender.class},
                        (proxy, method, args) -> {
                            if ("send".equals(method.getName()) && args != null && args[0] instanceof SimpleMailMessage simple) {
                                sentMessages.add(simple);
                            }
                            return null;
                        }
                )
        );
        ClaimNotificationConsumer consumer = new ClaimNotificationConsumer(emailService, objectMapper);

        ClaimNotificationEvent event = EmailDispatchServiceTest
                .baseEvent(ClaimNotificationType.CUSTOMER_REPAIR_IN_PROGRESS)
                .build();
        String json = objectMapper.writeValueAsString(event);

        consumer.onMessage(json);

        assertThat(sentMessages).hasSize(1);
        SimpleMailMessage mail = sentMessages.getFirst();
        assertThat(mail.getTo()).containsExactly("customer@example.com");
        assertThat(mail.getCc()).containsExactly("adjuster@protectyou.example");
        assertThat(mail.getText()).contains("Apex Auto Body").contains("742 Garage Way, Austin, TX 78701");
    }

    @Test
    void consumesDenialEventPreservingReasonAndComment() {
        List<SimpleMailMessage> sentMessages = new ArrayList<>();
        EmailDispatchService emailService = new EmailDispatchService(
                new NotificationProperties(
                        new NotificationProperties.Kafka(true, "claims.notifications", "claims-group"),
                        new NotificationProperties.Mail(true, "noreply@protectyou-insurance.local", ""),
                        null,
                        "http://localhost:4200",
                        "finance@protectyou-insurance.local",
                        "ProtectYou Finance Team"
                ),
                (JavaMailSender) Proxy.newProxyInstance(
                        JavaMailSender.class.getClassLoader(),
                        new Class<?>[]{JavaMailSender.class},
                        (proxy, method, args) -> {
                            if ("send".equals(method.getName()) && args != null && args[0] instanceof SimpleMailMessage simple) {
                                sentMessages.add(simple);
                            }
                            return null;
                        }
                )
        );
        ClaimNotificationConsumer consumer = new ClaimNotificationConsumer(emailService, objectMapper);

        ClaimNotificationEvent event = EmailDispatchServiceTest
                .baseEvent(ClaimNotificationType.CUSTOMER_CLAIM_DENIED)
                .denialReason("Finance rejected the claim: Exceeds policy coverage ceiling")
                .actionComment("Exceeds policy coverage ceiling")
                .build();

        consumer.onMessage(objectMapper.writeValueAsString(event));

        assertThat(sentMessages).hasSize(1);
        assertThat(sentMessages.getFirst().getText())
                .contains("Finance rejected the claim: Exceeds policy coverage ceiling")
                .contains("Reviewer Note: Exceeds policy coverage ceiling");
    }

    @Test
    void rejectsBlankOrMalformedKafkaPayload() {
        EmailDispatchService emailService = new EmailDispatchService(
                new NotificationProperties(null, null, null, null, null, null),
                (JavaMailSender) null
        );
        ClaimNotificationConsumer consumer = new ClaimNotificationConsumer(emailService, objectMapper);

        assertThatThrownBy(() -> consumer.onMessage("   "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> consumer.onMessage("{not-valid-json"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Invalid Kafka claim notification payload");
    }
}
