package com.ceci.claimsworkbenchapi.claims.dto;

import java.util.UUID;

public record ClaimCreatedDomainEvent(
        UUID claimId,
        UUID actorUserId,
        String comment
) {
}
