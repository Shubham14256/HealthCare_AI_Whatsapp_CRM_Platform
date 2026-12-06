package com.shubhstra.reminder.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import com.shubhstra.reminder.domain.EventStatus;
import com.shubhstra.reminder.domain.NotificationType;
import com.shubhstra.reminder.domain.ReminderEvent;

@Repository
public class OutboxStateRepository {

    private static final String LOCK_EVENT = """
            SELECT status, locked_by
            FROM reminder_outbox
            WHERE id = ?
            FOR UPDATE
            """;

    private final JdbcTemplate jdbcTemplate;

    public OutboxStateRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public int retryForDoctor(UUID eventId, UUID doctorId) {
        return jdbcTemplate.update("""
                UPDATE reminder_outbox
                SET status = 'PENDING',
                    attempts = 0,
                    next_attempt_at = now(),
                    locked_until = NULL,
                    locked_by = NULL,
                    last_error = NULL,
                    updated_at = now()
                WHERE id = ?
                  AND doctor_id = ?
                  AND status IN ('DEAD', 'FAILED')
                """, eventId, doctorId);
    }

    public Optional<EventStatus> findStatusForDoctor(UUID eventId, UUID doctorId) {
        List<String> statuses = jdbcTemplate.query("""
                SELECT status
                FROM reminder_outbox
                WHERE id = ? AND doctor_id = ?
                """, (resultSet, rowNumber) -> resultSet.getString("status"), eventId, doctorId);
        return statuses.stream().findFirst().map(EventStatus::valueOf);
    }

    public boolean extendLease(UUID eventId, String workerId, int leaseSeconds) {
        return jdbcTemplate.update("""
                UPDATE reminder_outbox
                SET locked_until = now() + (? * interval '1 second'),
                    updated_at = now()
                WHERE id = ?
                  AND status = 'PROCESSING'
                  AND locked_by = ?
                  AND locked_until > now()
                """, leaseSeconds, eventId, workerId) == 1;
    }

    @Transactional
    public boolean markSkipped(UUID eventId, String workerId, String reason) {
        return jdbcTemplate.update("""
                UPDATE reminder_outbox
                SET status = 'SKIPPED',
                    last_error = ?,
                    locked_until = NULL,
                    locked_by = NULL,
                    updated_at = now()
                WHERE id = ? AND status = 'PROCESSING' AND locked_by = ?
                """, reason, eventId, workerId) == 1;
    }

    /**
     * Commits the SENT transition with its appointment or recall marker so neither can persist alone.
     */
    @Transactional
    public boolean markSent(ReminderEvent event, String workerId, String providerMessageId) {
        int updated = jdbcTemplate.update("""
                UPDATE reminder_outbox
                SET status = 'SENT',
                    sent_at = now(),
                    provider_message_id = ?,
                    last_error = NULL,
                    locked_until = NULL,
                    locked_by = NULL,
                    updated_at = now()
                WHERE id = ? AND status = 'PROCESSING' AND locked_by = ?
                """, providerMessageId, event.getId(), workerId);
        if (updated != 1) {
            return false;
        }

        if (event.getType() == NotificationType.APPOINTMENT_REMINDER) {
            if (event.getAppointmentId() == null) {
                throw new IllegalStateException("Appointment reminder has no appointment ID");
            }
            requireRelatedRowUpdated(jdbcTemplate.update("""
                    UPDATE appointments
                    SET reminder_sent = true,
                        updated_at = now()
                    WHERE id = ? AND doctor_id = ? AND patient_id = ?
                    """, event.getAppointmentId(), event.getDoctorId(), event.getPatientId()),
                    "appointment reminder state");
        } else if (event.getType() == NotificationType.PATIENT_RECALL) {
            requireRelatedRowUpdated(jdbcTemplate.update("""
                    UPDATE patients
                    SET last_recall_sent = now()
                    WHERE id = ? AND doctor_id = ?
                    """, event.getPatientId(), event.getDoctorId()),
                    "patient recall state");
        }
        return true;
    }

    @Transactional
    public boolean markPending(
            UUID eventId,
            String workerId,
            Instant nextAttemptAt,
            String lastError) {
        return jdbcTemplate.update("""
                UPDATE reminder_outbox
                SET status = 'PENDING',
                    next_attempt_at = ?,
                    last_error = ?,
                    locked_until = NULL,
                    locked_by = NULL,
                    updated_at = now()
                WHERE id = ? AND status = 'PROCESSING' AND locked_by = ?
                """, nextAttemptAt, lastError, eventId, workerId) == 1;
    }

    /**
     * Locks the claimed row so writing its dead-letter copy and changing its state cannot split
     * across transactions or create duplicate dead-letter entries.
     */
    @Transactional
    public boolean moveToDeadLetter(UUID eventId, String workerId, String lastError) {
        List<LockedEvent> rows = jdbcTemplate.query(
                LOCK_EVENT,
                (resultSet, rowNumber) -> new LockedEvent(
                        resultSet.getString("status"),
                        resultSet.getString("locked_by")),
                eventId);
        if (rows.isEmpty()) {
            throw new IllegalStateException("Claimed reminder event no longer exists");
        }

        LockedEvent event = rows.get(0);
        if (EventStatus.SENT.name().equals(event.status())
                || EventStatus.DEAD.name().equals(event.status())) {
            return false;
        }
        if (!EventStatus.PROCESSING.name().equals(event.status())
                || !workerId.equals(event.lockedBy())) {
            return false;
        }

        int inserted = jdbcTemplate.update("""
                INSERT INTO reminder_dead_letter (
                    outbox_id, doctor_id, type, payload, attempts, last_error
                )
                SELECT id, doctor_id, type, payload, attempts, ?
                FROM reminder_outbox
                WHERE id = ?
                """, lastError, eventId);
        if (inserted != 1) {
            throw new IllegalStateException("Could not create reminder dead-letter row");
        }

        int updated = jdbcTemplate.update("""
                UPDATE reminder_outbox
                SET status = 'DEAD',
                    last_error = ?,
                    locked_until = NULL,
                    locked_by = NULL,
                    updated_at = now()
                WHERE id = ? AND status = 'PROCESSING' AND locked_by = ?
                """, lastError, eventId, workerId);
        if (updated != 1) {
            throw new IllegalStateException("Could not mark reminder event as DEAD");
        }
        return true;
    }

    private record LockedEvent(String status, String lockedBy) {
    }

    private void requireRelatedRowUpdated(int updated, String description) {
        if (updated != 1) {
            throw new IllegalStateException("Could not update " + description + " after sending");
        }
    }
}
