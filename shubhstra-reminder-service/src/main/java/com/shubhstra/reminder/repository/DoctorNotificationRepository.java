package com.shubhstra.reminder.repository;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class DoctorNotificationRepository {

    private static final String FIND_NOTIFICATION_DETAILS = """
            SELECT id, name, clinic_name, whatsapp_phone_number_id, whatsapp_access_token
            FROM doctors
            WHERE id = ?
            """;

    private final JdbcTemplate jdbcTemplate;

    public DoctorNotificationRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(readOnly = true)
    public DoctorNotificationDetails findNotificationDetails(UUID doctorId) {
        return jdbcTemplate.queryForObject(
                FIND_NOTIFICATION_DETAILS,
                (resultSet, rowNumber) -> new DoctorNotificationDetails(
                        resultSet.getObject("id", UUID.class),
                        resultSet.getString("name"),
                        resultSet.getString("clinic_name"),
                        resultSet.getString("whatsapp_phone_number_id"),
                        resultSet.getString("whatsapp_access_token")),
                doctorId);
    }
}
