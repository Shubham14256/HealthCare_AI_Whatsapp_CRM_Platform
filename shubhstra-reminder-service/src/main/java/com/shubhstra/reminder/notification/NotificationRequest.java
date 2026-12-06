package com.shubhstra.reminder.notification;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record NotificationRequest(
        UUID doctorId,
        String recipient,
        String templateName,
        String languageCode,
        List<Map<String, Object>> components,
        String doctorPhoneNumberId,
        String doctorAccessToken) {

    public NotificationRequest {
        components = List.copyOf(components);
    }
}
