package com.ceci.claimsworkbenchapi.notifications.service;

/**
 * Thrown when a Kafka notification record cannot be parsed into a valid event and
 * should bypass retries and route directly to the dead-letter topic.
 */
public class InvalidNotificationPayloadException extends IllegalStateException {

    public InvalidNotificationPayloadException(String message, Throwable cause) {
        super(message, cause);
    }
}
