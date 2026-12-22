package com.ceci.claimsworkbenchapi.claims.entity;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum ClaimStatus {
    SUBMITTED("Submitted"),
    PENDING_DIRECTOR_APPROVAL("Pending Director Approval"),
    PENDING_FINANCE_APPROVAL("Pending Finance Approval"),
    DENIED("Denied"),
    CUSTOMER_CLAIM_PENDING("Customer Claim Pending"),
    CUSTOMER_CLAIM_SUCCESSFUL("Customer Claim Successful");

    private final String displayName;

    public boolean isOpen() {
        return this != DENIED && this != CUSTOMER_CLAIM_SUCCESSFUL;
    }
}
