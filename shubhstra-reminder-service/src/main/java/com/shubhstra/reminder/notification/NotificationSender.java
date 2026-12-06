package com.shubhstra.reminder.notification;

public interface NotificationSender {

    SendResult send(NotificationRequest request);
}
