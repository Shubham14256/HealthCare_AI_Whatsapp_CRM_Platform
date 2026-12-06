package com.shubhstra.reminder.controller;

import java.util.UUID;

import com.shubhstra.reminder.domain.EventStatus;

public record RetryResponse(UUID id, EventStatus status) {
}
