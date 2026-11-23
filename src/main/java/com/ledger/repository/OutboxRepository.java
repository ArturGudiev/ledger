
package com.ledger.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ledger.model.OutboxEvent;
import com.ledger.model.OutboxEvent.Status;

public interface OutboxRepository extends JpaRepository<OutboxEvent, Long> {
    
    @Query(
        value = """
            select *
            from outbox_events
            where status = 'PENDING'
              and available_at <= :availableAt
            order by id
            limit :batchSize
            for update skip locked
            """,
        nativeQuery = true
    )
    List<OutboxEvent> lockNextBatch(@Param("availableAt") Instant availableAt,
    	    @Param("batchSize") int batchSize);

    long countByStatus(Status status);

    Optional<OutboxEvent> findFirstByEventTypeOrderByIdDesc(String eventType);
}
