package com.ceci.claimsworkbenchapi.notifications.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.notifications")
public record NotificationProperties(
        @Valid Kafka kafka,
        @Valid Mail mail,
        @NotBlank String appBaseUrl,
        @NotBlank String financeRecipientEmail,
        String financeRecipientName
) {

    public NotificationProperties {
        kafka = kafka == null ? new Kafka(false, null, null) : kafka;
        mail = mail == null ? new Mail(false, null, null) : mail;
        appBaseUrl = (appBaseUrl == null || appBaseUrl.isBlank())
                ? "http://localhost:4200"
                : appBaseUrl.trim().replaceAll("/+$", "");
        financeRecipientEmail = (financeRecipientEmail == null || financeRecipientEmail.isBlank())
                ? "finance@protectyou-insurance.local"
                : financeRecipientEmail.trim();
        financeRecipientName = (financeRecipientName == null || financeRecipientName.isBlank())
                ? "ProtectYou Finance Team"
                : financeRecipientName.trim();
    }

    public record Kafka(
            boolean enabled,
            @NotBlank String topic,
            @NotBlank String consumerGroupId
    ) {
        public Kafka {
            topic = (topic == null || topic.isBlank()) ? "claims.notifications" : topic.trim();
            consumerGroupId = (consumerGroupId == null || consumerGroupId.isBlank())
                    ? "claims-workbench-notifications"
                    : consumerGroupId.trim();
        }
    }

    public record Mail(
            boolean enabled,
            @NotBlank String from,
            String replyTo
    ) {
        public Mail {
            from = (from == null || from.isBlank())
                    ? "noreply@protectyou-insurance.local"
                    : from.trim();
            replyTo = replyTo == null ? "" : replyTo.trim();
        }
    }
}
