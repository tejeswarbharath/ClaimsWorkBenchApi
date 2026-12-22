package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;

public interface ClaimNotificationPort {

    void publish(ClaimNotificationEvent event);

    default boolean persistsInCurrentTransaction() {
        return false;
    }
}
