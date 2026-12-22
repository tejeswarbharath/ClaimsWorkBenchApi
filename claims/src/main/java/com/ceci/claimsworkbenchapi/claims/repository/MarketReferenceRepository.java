package com.ceci.claimsworkbenchapi.claims.repository;

import com.ceci.claimsworkbenchapi.claims.entity.MarketReference;
import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.Optional;

public interface MarketReferenceRepository extends Repository<MarketReference, String> {

    List<MarketReference> findByActiveTrueOrderByCodeAsc();

    Optional<MarketReference> findById(String code);
}
