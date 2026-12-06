package com.shubhstra.reminder.repository;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class AppointmentNotificationRepository {

    private static final String FIND_NOTIFICATION_DETAILS = """
            SELECT id, status, appointment_time
            FROM appointments
            WHERE id = ? AND doctor_id = ? AND patient_id = ?
            """;

    private final JdbcTemplate jdbcTemplate;

    public AppointmentNotificationRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(readOnly = true)
    public AppointmentNotificationDetails findNotificationDetails(
            UUID appointmentId,
            UUID doctorId,
            UUID patientId) {
        return jdbcTemplate.queryForObject(
                FIND_NOTIFICATION_DETAILS,
                (resultSet, rowNumber) -> new AppointmentNotificationDetails(
                        resultSet.getObject("id", UUID.class),
                        resultSet.getString("status"),
                        resultSet.getTimestamp("appointment_time").toInstant()),
                appointmentId,
                doctorId,
                patientId);
    }
}
