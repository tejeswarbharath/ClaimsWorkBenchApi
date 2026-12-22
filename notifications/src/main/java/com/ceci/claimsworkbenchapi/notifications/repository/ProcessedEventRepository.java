package com.ceci.claimsworkbenchapi.notifications.repository;

import com.ceci.claimsworkbenchapi.notifications.entity.ProcessedEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ProcessedEventRepository extends JpaRepository<ProcessedEvent, UUID> {

    boolean existsByEventId(UUID eventId);

    List<ProcessedEvent> findByClaimIdOrderByProcessedAtDesc(UUID claimId);

    long countByClaimId(UUID claimId);
}
