package com.shubhstra.reminder.controller;

import java.util.List;

public record ReminderPageResponse<T>(
        List<T> items,
        int page,
        int size,
        long totalElements,
        int totalPages) {
}
