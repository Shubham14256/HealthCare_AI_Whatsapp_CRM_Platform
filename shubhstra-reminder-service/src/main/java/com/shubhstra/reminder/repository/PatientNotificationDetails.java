package com.shubhstra.reminder.repository;

import java.util.UUID;

public record PatientNotificationDetails(
        UUID id,
        String phoneNumber,
        String name,
        String preferredLanguage) {
}
