package com.ceci.claimsworkbenchapi.notifications.entity;

public enum OutboxStatus {
    PENDING,
    IN_PROGRESS,
    SENT,
    DEAD_LETTER
}
