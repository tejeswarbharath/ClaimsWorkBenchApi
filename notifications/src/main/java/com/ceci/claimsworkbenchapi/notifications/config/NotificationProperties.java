package com.ceci.claimsworkbenchapi.notifications.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.notifications")
public record NotificationProperties(
        @Valid Kafka kafka,
        @Valid Mail mail,
        @Valid Outbox outbox,
        @NotBlank String appBaseUrl,
        @NotBlank String financeRecipientEmail,
        String financeRecipientName
) {

    public NotificationProperties {
        kafka = kafka == null ? Kafka.defaults(false, null, null) : kafka;
        mail = mail == null ? new Mail(false, null, null) : mail;
        outbox = outbox == null ? new Outbox(false, false, 0, 0, 0, 0, 0, 0) : outbox;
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
            @NotBlank String consumerGroupId,
            String dltTopic,
            @Min(0) Integer consumerMaxRetries,
            @Min(100) Long consumerRetryInitialIntervalMs,
            @Min(100) Long consumerRetryMaxIntervalMs
    ) {
        public Kafka {
            topic = (topic == null || topic.isBlank()) ? "claims.notifications" : topic.trim();
            consumerGroupId = (consumerGroupId == null || consumerGroupId.isBlank())
                    ? "claims-workbench-notifications"
                    : consumerGroupId.trim();
            dltTopic = (dltTopic == null || dltTopic.isBlank())
                    ? topic + ".dlt"
                    : dltTopic.trim();
            consumerMaxRetries = consumerMaxRetries == null ? 3 : consumerMaxRetries;
            consumerRetryInitialIntervalMs = (consumerRetryInitialIntervalMs == null || consumerRetryInitialIntervalMs <= 0)
                    ? 1_000L
                    : consumerRetryInitialIntervalMs;
            consumerRetryMaxIntervalMs = (consumerRetryMaxIntervalMs == null || consumerRetryMaxIntervalMs <= 0)
                    ? 30_000L
                    : consumerRetryMaxIntervalMs;
        }

        public static Kafka defaults(boolean enabled, String topic, String consumerGroupId) {
            return new Kafka(enabled, topic, consumerGroupId, null, 3, 1_000L, 30_000L);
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

    public record Outbox(
            boolean enabled,
            boolean relayEnabled,
            @Min(1) int batchSize,
            @Min(1) int maxAttempts,
            @Min(100) long initialBackoffMs,
            @Min(1000) long maxBackoffMs,
            @Min(500) long sendTimeoutMs,
            @Min(5000) long leaseDurationMs
    ) {
        public Outbox {
            batchSize = batchSize <= 0 ? 50 : batchSize;
            maxAttempts = maxAttempts <= 0 ? 5 : maxAttempts;
            initialBackoffMs = initialBackoffMs <= 0 ? 5_000L : initialBackoffMs;
            maxBackoffMs = maxBackoffMs <= 0 ? 300_000L : maxBackoffMs;
            sendTimeoutMs = sendTimeoutMs <= 0 ? 5_000L : sendTimeoutMs;
            leaseDurationMs = leaseDurationMs <= 0 ? 30_000L : leaseDurationMs;
        }
    }
}
