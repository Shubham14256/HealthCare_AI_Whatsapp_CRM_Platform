package com.shubhstra.reminder.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.shubhstra.reminder.domain.NotificationType;

@Repository
public class DeadLetterRepository {

    private final JdbcTemplate jdbcTemplate;

    public DeadLetterRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Page<DeadLetterRecord> findByDoctorId(UUID doctorId, Pageable pageable) {
        Long total = jdbcTemplate.queryForObject("""
                SELECT count(*)
                FROM reminder_dead_letter
                WHERE doctor_id = ?
                """, Long.class, doctorId);
        List<DeadLetterRecord> records = jdbcTemplate.query("""
                SELECT id, outbox_id, type, attempts, last_error, moved_at
                FROM reminder_dead_letter
                WHERE doctor_id = ?
                ORDER BY moved_at DESC
                LIMIT ? OFFSET ?
                """, (resultSet, rowNumber) -> new DeadLetterRecord(
                resultSet.getObject("id", UUID.class),
                resultSet.getObject("outbox_id", UUID.class),
                NotificationType.valueOf(resultSet.getString("type")),
                resultSet.getInt("attempts"),
                resultSet.getString("last_error"),
                resultSet.getTimestamp("moved_at").toInstant()),
                doctorId, pageable.getPageSize(), pageable.getOffset());
        return new PageImpl<>(records, pageable, total == null ? 0 : total);
    }
}
