package com.ceci.claimsworkbenchapi.claims.repository;

import com.ceci.claimsworkbenchapi.claims.entity.Claimant;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface ClaimantRepository extends JpaRepository<Claimant, UUID> {
}
