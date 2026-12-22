package com.ceci.claimsworkbenchapi.notifications.repository;

import com.ceci.claimsworkbenchapi.notifications.entity.OutboxStatus;
import com.ceci.claimsworkbenchapi.notifications.entity.TransactionalOutbox;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface TransactionalOutboxRepository extends JpaRepository<TransactionalOutbox, UUID> {

    @Query(value = """
            SELECT *
            FROM transactional_outbox
            WHERE status IN ('PENDING', 'IN_PROGRESS')
              AND next_attempt_at <= :now
            ORDER BY next_attempt_at ASC, created_at ASC
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<TransactionalOutbox> findDueForUpdate(
            @Param("now") Instant now,
            @Param("batchSize") int batchSize
    );

    List<TransactionalOutbox> findByAggregateIdOrderByCreatedAtAsc(UUID aggregateId);

    long countByStatus(OutboxStatus status);
}
