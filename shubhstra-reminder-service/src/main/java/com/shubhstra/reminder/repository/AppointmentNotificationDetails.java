package com.shubhstra.reminder.repository;

import java.time.Instant;
import java.util.UUID;

public record AppointmentNotificationDetails(
        UUID id,
        String status,
        Instant appointmentTime) {
}
