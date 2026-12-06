package com.shubhstra.reminder.repository;

import java.time.Instant;
import java.util.UUID;

import com.shubhstra.reminder.domain.NotificationType;

public record DeadLetterRecord(
        UUID id,
        UUID outboxId,
        NotificationType type,
        int attempts,
        String lastError,
        Instant movedAt) {
}
