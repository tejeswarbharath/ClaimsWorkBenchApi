package com.ceci.claimsworkbenchapi.notifications.service;

import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationType;

import java.util.List;

public record ComposedEmail(
        ClaimNotificationType type,
        String to,
        List<String> cc,
        String subject,
        String body,
        List<String> attachedFileNames
) {
    public ComposedEmail(
            ClaimNotificationType type,
            String to,
            List<String> cc,
            String subject,
            String body
    ) {
        this(type, to, cc, subject, body, List.of());
    }

    public ComposedEmail {
        cc = cc == null ? List.of() : List.copyOf(cc);
        attachedFileNames = attachedFileNames == null ? List.of() : List.copyOf(attachedFileNames);
    }

    public ComposedEmail withAttachedFileNames(List<String> files) {
        return new ComposedEmail(type, to, cc, subject, body, files);
    }
}
