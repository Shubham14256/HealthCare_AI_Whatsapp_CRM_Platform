package com.shubhstra.reminder.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.shubhstra.reminder.domain.EventStatus;
import com.shubhstra.reminder.domain.ReminderEvent;

public interface OutboxRepository extends JpaRepository<ReminderEvent, UUID> {

    long countByStatus(EventStatus status);

    Page<ReminderEvent> findAllByDoctorIdOrderByCreatedAtDesc(UUID doctorId, Pageable pageable);

    Page<ReminderEvent> findAllByDoctorIdAndStatusOrderByCreatedAtDesc(
            UUID doctorId,
            EventStatus status,
            Pageable pageable);

    // SKIP LOCKED lets concurrent instances claim different rows without waiting on each other.
    // The lease makes a claimed row recoverable if its worker exits before completing delivery.
    @Transactional
    @Query(value = """
            WITH claimed AS (
                UPDATE reminder_outbox
                SET status = 'PROCESSING',
                    locked_by = :workerId,
                    locked_until = now() + (:leaseSeconds * interval '1 second'),
                    attempts = attempts + 1,
                    updated_at = now()
                WHERE id IN (
                    SELECT id
                    FROM reminder_outbox
                    WHERE (status = 'PENDING' AND next_attempt_at <= now())
                       OR (status = 'PROCESSING' AND locked_until < now())
                    ORDER BY next_attempt_at
                    LIMIT :batchSize
                    FOR UPDATE SKIP LOCKED
                )
                RETURNING *
            )
            SELECT * FROM claimed
            """, nativeQuery = true)
    List<ReminderEvent> claimBatch(
            @Param("workerId") String workerId,
            @Param("leaseSeconds") int leaseSeconds,
            @Param("batchSize") int batchSize);
}
