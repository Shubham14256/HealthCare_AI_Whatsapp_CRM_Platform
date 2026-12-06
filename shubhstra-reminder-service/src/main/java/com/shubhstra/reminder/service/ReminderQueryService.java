package com.shubhstra.reminder.service;

import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import com.shubhstra.reminder.controller.DeadLetterResponse;
import com.shubhstra.reminder.controller.ReminderPageResponse;
import com.shubhstra.reminder.controller.ReminderResponse;
import com.shubhstra.reminder.controller.RetryResponse;
import com.shubhstra.reminder.domain.EventStatus;
import com.shubhstra.reminder.domain.ReminderEvent;
import com.shubhstra.reminder.exception.ConflictException;
import com.shubhstra.reminder.exception.ResourceNotFoundException;
import com.shubhstra.reminder.repository.DeadLetterRecord;
import com.shubhstra.reminder.repository.DeadLetterRepository;
import com.shubhstra.reminder.repository.OutboxRepository;
import com.shubhstra.reminder.repository.OutboxStateRepository;
import com.shubhstra.reminder.security.CurrentDoctorProvider;

@Service
public class ReminderQueryService {

    private final CurrentDoctorProvider currentDoctorProvider;
    private final OutboxRepository outboxRepository;
    private final DeadLetterRepository deadLetterRepository;
    private final OutboxStateRepository outboxStateRepository;

    public ReminderQueryService(
            CurrentDoctorProvider currentDoctorProvider,
            OutboxRepository outboxRepository,
            DeadLetterRepository deadLetterRepository,
            OutboxStateRepository outboxStateRepository) {
        this.currentDoctorProvider = currentDoctorProvider;
        this.outboxRepository = outboxRepository;
        this.deadLetterRepository = deadLetterRepository;
        this.outboxStateRepository = outboxStateRepository;
    }

    /**
     * Restricts reminder listings to the doctor resolved from the verified JWT, never a request parameter.
     */
    public ReminderPageResponse<ReminderResponse> findReminders(EventStatus status, int page, int size) {
        UUID doctorId = currentDoctorProvider.currentDoctorId();
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<ReminderEvent> events = status == null
                ? outboxRepository.findAllByDoctorIdOrderByCreatedAtDesc(doctorId, pageable)
                : outboxRepository.findAllByDoctorIdAndStatusOrderByCreatedAtDesc(doctorId, status, pageable);
        Page<ReminderResponse> responses = events.map(this::toReminderResponse);
        return pageResponse(responses);
    }

    /**
     * Lists only this doctor's dead-letter records and omits payload data that may contain patient details.
     */
    public ReminderPageResponse<DeadLetterResponse> findDeadLetters(int page, int size) {
        UUID doctorId = currentDoctorProvider.currentDoctorId();
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "movedAt"));
        Page<DeadLetterResponse> responses = deadLetterRepository.findByDoctorId(doctorId, pageable)
                .map(this::toDeadLetterResponse);
        return pageResponse(responses);
    }

    /**
     * Retries a terminal event only when its doctor ownership and DEAD/FAILED status match atomically.
     */
    public RetryResponse retry(UUID eventId) {
        UUID doctorId = currentDoctorProvider.currentDoctorId();
        if (outboxStateRepository.retryForDoctor(eventId, doctorId) == 1) {
            return new RetryResponse(eventId, EventStatus.PENDING);
        }
        if (outboxStateRepository.findStatusForDoctor(eventId, doctorId).isEmpty()) {
            throw new ResourceNotFoundException("Reminder event was not found");
        }
        throw new ConflictException("Only DEAD or FAILED reminder events can be retried");
    }

    private ReminderResponse toReminderResponse(ReminderEvent event) {
        return new ReminderResponse(
                event.getId(),
                event.getPatientId(),
                event.getAppointmentId(),
                event.getType(),
                event.getStatus(),
                event.getAttempts(),
                event.getMaxAttempts(),
                event.getNextAttemptAt(),
                event.getCreatedAt(),
                event.getSentAt(),
                event.getLastError());
    }

    private DeadLetterResponse toDeadLetterResponse(DeadLetterRecord record) {
        return new DeadLetterResponse(
                record.id(),
                record.outboxId(),
                record.type(),
                record.attempts(),
                record.lastError(),
                record.movedAt());
    }

    private <T> ReminderPageResponse<T> pageResponse(Page<T> page) {
        return new ReminderPageResponse<>(
                page.getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages());
    }
}
