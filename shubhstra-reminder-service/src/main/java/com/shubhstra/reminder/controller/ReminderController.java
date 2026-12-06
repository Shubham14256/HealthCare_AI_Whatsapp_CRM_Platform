package com.shubhstra.reminder.controller;

import java.time.Instant;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import com.shubhstra.reminder.domain.EventStatus;
import com.shubhstra.reminder.service.ReminderQueryService;

@RestController
@RequestMapping("/api/v1/reminders")
@Validated
public class ReminderController {

    private final String serviceName;
    private final String version;
    private final ReminderQueryService reminderQueryService;

    public ReminderController(
            @Value("${spring.application.name}") String serviceName,
            @Value("${info.app.version}") String version,
            ReminderQueryService reminderQueryService) {
        this.serviceName = serviceName;
        this.version = version;
        this.reminderQueryService = reminderQueryService;
    }

    @GetMapping("/ping")
    public PingResponse ping() {
        return new PingResponse(serviceName, version, Instant.now());
    }

    @GetMapping
    public ReminderPageResponse<ReminderResponse> reminders(
            @RequestParam(required = false) EventStatus status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return reminderQueryService.findReminders(status, page, size);
    }

    @GetMapping("/dead-letter")
    public ReminderPageResponse<DeadLetterResponse> deadLetters(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return reminderQueryService.findDeadLetters(page, size);
    }

    @PostMapping("/{id}/retry")
    public RetryResponse retry(@PathVariable UUID id) {
        return reminderQueryService.retry(id);
    }

    public record PingResponse(String service, String version, Instant time) {
    }
}
