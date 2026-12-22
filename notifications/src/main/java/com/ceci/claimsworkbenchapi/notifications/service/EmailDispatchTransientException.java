package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationType;
import lombok.Getter;

import java.util.UUID;

/**
 * Structured non-blocking fallback signal thrown when email dispatch is rejected
 * by a CircuitBreaker or Bulkhead so outbox relay and Kafka retry pipelines can
 * defer and retry cleanly without hanging caller threads.
 */
@Getter
public class EmailDispatchTransientException extends RuntimeException {

    public enum FailureReason {
        CIRCUIT_OPEN,
        BULKHEAD_FULL,
        ATTACHMENT_STORAGE_UNAVAILABLE
    }

    private final UUID claimId;
    private final ClaimNotificationType notificationType;
    private final FailureReason reason;

    public EmailDispatchTransientException(
            UUID claimId,
            ClaimNotificationType notificationType,
            FailureReason reason,
            String message,
            Throwable cause
    ) {
        super(message, cause);
        this.claimId = claimId;
        this.notificationType = notificationType;
        this.reason = reason;
    }
}
