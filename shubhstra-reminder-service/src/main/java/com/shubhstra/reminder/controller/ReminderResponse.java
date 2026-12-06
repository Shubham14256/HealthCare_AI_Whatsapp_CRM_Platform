package com.shubhstra.reminder.controller;

import java.time.Instant;
import java.util.UUID;

import com.shubhstra.reminder.domain.EventStatus;
import com.shubhstra.reminder.domain.NotificationType;

public record ReminderResponse(
        UUID id,
        UUID patientId,
        UUID appointmentId,
        NotificationType type,
        EventStatus status,
        int attempts,
        int maxAttempts,
        Instant nextAttemptAt,
        Instant createdAt,
        Instant sentAt,
        String lastError) {
}
