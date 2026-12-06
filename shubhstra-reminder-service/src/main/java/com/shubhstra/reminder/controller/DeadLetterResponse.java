package com.shubhstra.reminder.controller;

import java.time.Instant;
import java.util.UUID;

import com.shubhstra.reminder.domain.NotificationType;

public record DeadLetterResponse(
        UUID id,
        UUID outboxId,
        NotificationType type,
        int attempts,
        String lastError,
        Instant movedAt) {
}
