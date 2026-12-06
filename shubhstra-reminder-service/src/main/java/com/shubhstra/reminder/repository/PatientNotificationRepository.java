package com.shubhstra.reminder.repository;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class PatientNotificationRepository {

    private static final String FIND_NOTIFICATION_DETAILS = """
            SELECT id, phone_number, name, preferred_language
            FROM patients
            WHERE id = ?
            """;

    private final JdbcTemplate jdbcTemplate;

    public PatientNotificationRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(readOnly = true)
    public PatientNotificationDetails findNotificationDetails(UUID patientId) {
        return jdbcTemplate.queryForObject(
                FIND_NOTIFICATION_DETAILS,
                (resultSet, rowNumber) -> new PatientNotificationDetails(
                        resultSet.getObject("id", UUID.class),
                        resultSet.getString("phone_number"),
                        resultSet.getString("name"),
                        resultSet.getString("preferred_language")),
                patientId);
    }
}
