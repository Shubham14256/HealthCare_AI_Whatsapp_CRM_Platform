package com.shubhstra.reminder.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class DoctorIdentityRepository {

    private final JdbcTemplate jdbcTemplate;

    public DoctorIdentityRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<UUID> findDoctorIdByAuthUserId(UUID authUserId) {
        List<UUID> matches = jdbcTemplate.query("""
                SELECT id
                FROM doctors
                WHERE auth_user_id = ?
                LIMIT 2
                """, (resultSet, rowNumber) -> resultSet.getObject("id", UUID.class), authUserId);
        if (matches.size() > 1) {
            throw new IllegalStateException("More than one doctor account matches the Auth user ID");
        }
        return matches.stream().findFirst();
    }

    public Optional<UUID> findDoctorIdByEmail(String email) {
        List<UUID> matches = jdbcTemplate.query("""
                SELECT id AS doctor_id
                FROM doctors
                WHERE lower(email) = lower(?)
                LIMIT 2
                """, (resultSet, rowNumber) -> resultSet.getObject("doctor_id", UUID.class), email);
        if (matches.size() > 1) {
            throw new IllegalStateException("More than one doctor account matches the verified email");
        }
        return matches.stream().findFirst();
    }
}
