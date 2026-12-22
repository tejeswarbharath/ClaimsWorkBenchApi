package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationType;

import java.util.List;

public record ComposedEmail(
        ClaimNotificationType type,
        String to,
        List<String> cc,
        String subject,
        String body
) {
    public ComposedEmail {
        cc = cc == null ? List.of() : List.copyOf(cc);
    }
}
