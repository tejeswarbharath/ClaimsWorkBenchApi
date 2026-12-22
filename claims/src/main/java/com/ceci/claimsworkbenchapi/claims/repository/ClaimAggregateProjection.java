package com.ceci.claimsworkbenchapi.claims.repository;

import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.entity.Market;

import java.math.BigDecimal;

public interface ClaimAggregateProjection {

    ClaimStatus getStatus();

    Market getMarket();

    String getCurrency();

    long getClaimCount();

    BigDecimal getRepairSum();

    BigDecimal getInsuredSum();
}
