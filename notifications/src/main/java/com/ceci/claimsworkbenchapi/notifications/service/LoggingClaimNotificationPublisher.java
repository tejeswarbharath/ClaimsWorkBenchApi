package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.notifications.kafka.enabled", havingValue = "false", matchIfMissing = true)
public class LoggingClaimNotificationPublisher implements ClaimNotificationPort {

    private final EmailDispatchService emailDispatchService;

    @Override
    public void publish(ClaimNotificationEvent event) {
        Objects.requireNonNull(event, "ClaimNotificationEvent must not be null");
        ClaimNotificationEvent normalized = event.normalized();
        log.info("[Notifications Direct Fallback] Kafka disabled; dispatching {} directly for claim {}",
                normalized.type(), normalized.claimId());
        emailDispatchService.dispatch(normalized);
    }
}
