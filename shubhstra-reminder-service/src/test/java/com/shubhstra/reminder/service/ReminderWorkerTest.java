package com.shubhstra.reminder.service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.shubhstra.reminder.domain.EventStatus;
import com.shubhstra.reminder.domain.ReminderEvent;
import com.shubhstra.reminder.notification.PermanentSendException;
import com.shubhstra.reminder.notification.RetryableSendException;
import com.shubhstra.reminder.notification.SendResult;
import com.shubhstra.reminder.repository.OutboxRepository;
import com.shubhstra.reminder.repository.OutboxStateRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReminderWorkerTest {

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID DOCTOR_ID = UUID.randomUUID();

    @Mock
    private OutboxRepository outboxRepository;

    @Mock
    private OutboxStateRepository outboxStateRepository;

    @Mock
    private NotificationService notificationService;

    @Mock
    private RetryService retryService;

    @Mock
    private ReminderEvent reminderEvent;

    private ReminderWorker worker;

    @BeforeEach
    void setUp() {
        worker = new ReminderWorker(
                outboxRepository, outboxStateRepository, notificationService, retryService, 5, 30, "worker-1");
        lenient().when(outboxRepository.claimBatch("worker-1", 30, 5)).thenReturn(List.of(reminderEvent));
        lenient().when(outboxRepository.findById(EVENT_ID)).thenReturn(Optional.of(reminderEvent));
        lenient().when(reminderEvent.getId()).thenReturn(EVENT_ID);
        lenient().when(reminderEvent.getDoctorId()).thenReturn(DOCTOR_ID);
        lenient().when(reminderEvent.getStatus()).thenReturn(EventStatus.PROCESSING);
        lenient().when(reminderEvent.getLockedBy()).thenReturn("worker-1");
        lenient().when(reminderEvent.getAttempts()).thenReturn(1);
        lenient().when(reminderEvent.getMaxAttempts()).thenReturn(5);
        lenient().when(outboxStateRepository.markSent(reminderEvent, "worker-1", "wamid.123"))
                .thenReturn(true);
    }

    @Test
    void should_markSent_when_notificationSucceeds() {
        when(notificationService.process(reminderEvent, "worker-1", 30))
                .thenReturn(Optional.of(new SendResult("wamid.123")));

        worker.processDueEvents();

        verify(outboxStateRepository).markSent(reminderEvent, "worker-1", "wamid.123");
    }

    @Test
    void should_returnToPendingWithLaterAttempt_when_retryableFailureAndAttemptsRemain() {
        Instant nextAttemptAt = Instant.now().plusSeconds(45);
        when(notificationService.process(reminderEvent, "worker-1", 30))
                .thenThrow(new RetryableSendException("HTTP_503", "Provider temporarily unavailable"));
        when(retryService.computeNextAttemptAt(1)).thenReturn(nextAttemptAt);
        when(outboxStateRepository.markPending(
                eq(EVENT_ID), eq("worker-1"), eq(nextAttemptAt), any())).thenReturn(true);

        worker.processDueEvents();

        ArgumentCaptor<String> errorCaptor = ArgumentCaptor.forClass(String.class);
        verify(outboxStateRepository).markPending(
                eq(EVENT_ID), eq("worker-1"), eq(nextAttemptAt), errorCaptor.capture());
        assertThat(nextAttemptAt).isAfter(Instant.now());
        assertThat(errorCaptor.getValue()).contains("HTTP_503", "Provider temporarily unavailable");
    }

    @Test
    void should_moveToDeadLetter_when_permanentFailureOccurs() {
        when(notificationService.process(reminderEvent, "worker-1", 30))
                .thenThrow(new PermanentSendException("HTTP_400", "Invalid template"));
        when(outboxStateRepository.moveToDeadLetter(EVENT_ID, "worker-1", "HTTP_400: Invalid template"))
                .thenReturn(true);

        worker.processDueEvents();

        verify(outboxStateRepository).moveToDeadLetter(
                EVENT_ID, "worker-1", "HTTP_400: Invalid template");
        verify(outboxStateRepository, never()).markPending(any(), any(), any(), any());
    }

    @Test
    void should_moveToDeadLetter_when_maxAttemptsAreReached() {
        when(reminderEvent.getAttempts()).thenReturn(5);
        when(notificationService.process(reminderEvent, "worker-1", 30))
                .thenThrow(new RetryableSendException("HTTP_429", "Rate limited"));
        when(outboxStateRepository.moveToDeadLetter(EVENT_ID, "worker-1", "HTTP_429: Rate limited"))
                .thenReturn(true);

        worker.processDueEvents();

        verify(outboxStateRepository).moveToDeadLetter(
                EVENT_ID, "worker-1", "HTTP_429: Rate limited");
        verify(retryService, never()).computeNextAttemptAt(anyInt());
    }

    @Test
    void should_skipSending_when_eventIsAlreadySent() {
        when(reminderEvent.getStatus()).thenReturn(EventStatus.SENT);

        worker.processDueEvents();

        verify(notificationService, never()).process(any(), any(), anyInt());
        verify(outboxStateRepository, never()).markSent(any(), any(), any());
    }

    @Test
    void should_notMarkSent_when_notificationServiceSkipsDelivery() {
        when(notificationService.process(reminderEvent, "worker-1", 30)).thenReturn(Optional.empty());

        worker.processDueEvents();

        verify(outboxStateRepository, never()).markSent(any(), any(), any());
    }
}
