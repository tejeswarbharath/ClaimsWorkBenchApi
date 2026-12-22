package com.ceci.claimsworkbenchapi.claims.entity;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum SettlementType {
    CASHLESS_GARAGE_REPAIR("Cashless Garage Repair"),
    BILL_REIMBURSEMENT("Bill Reimbursement"),
    REPAIR_COSTS("Repair Costs"),
    REPLACEMENT_VALUE_OF_LOST_ITEMS("Replacement Value of Lost Items");

    private final String displayName;
}
