package com.shubhstra.reminder.repository;

import java.util.UUID;

public record DoctorNotificationDetails(
        UUID id,
        String name,
        String clinicName,
        String whatsappPhoneNumberId,
        String whatsappAccessToken) {
}
