package com.shubhstra.reminder.service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.shubhstra.reminder.domain.EventStatus;
import com.shubhstra.reminder.domain.ReminderEvent;
import com.shubhstra.reminder.notification.PermanentSendException;
import com.shubhstra.reminder.notification.RetryableSendException;
import com.shubhstra.reminder.notification.SendFailure;
import com.shubhstra.reminder.notification.SendResult;
import com.shubhstra.reminder.repository.OutboxRepository;
import com.shubhstra.reminder.repository.OutboxStateRepository;

@Service
@Lazy(false)
public class ReminderWorker {

    private static final Logger logger = LoggerFactory.getLogger(ReminderWorker.class);

    private final OutboxRepository outboxRepository;
    private final OutboxStateRepository outboxStateRepository;
    private final NotificationService notificationService;
    private final RetryService retryService;
    private final int batchSize;
    private final int leaseSeconds;
    private final String workerId;

    public ReminderWorker(
            OutboxRepository outboxRepository,
            OutboxStateRepository outboxStateRepository,
            NotificationService notificationService,
            RetryService retryService,
            @Value("${worker.batch-size:3}") int batchSize,
            @Value("${worker.lease-seconds:60}") int leaseSeconds,
            @Value("${worker.id:local-worker}") String workerId) {
        this.outboxRepository = outboxRepository;
        this.outboxStateRepository = outboxStateRepository;
        this.notificationService = notificationService;
        this.retryService = retryService;
        this.batchSize = batchSize;
        this.leaseSeconds = leaseSeconds;
        this.workerId = workerId;
    }

    /**
     * Claims work briefly and delivers after the claim transaction ends so slow provider calls
     * never hold database row locks.
     */
    @Scheduled(fixedDelayString = "${worker.poll-delay-ms:5000}")
    public void processDueEvents() {
        List<ReminderEvent> claimedEvents =
                outboxRepository.claimBatch(workerId, leaseSeconds, batchSize);

        for (ReminderEvent event : claimedEvents) {
            processEvent(event);
        }
    }

    private void processEvent(ReminderEvent claimedEvent) {
        MDC.put("eventId", claimedEvent.getId().toString());
        MDC.put("doctorId", claimedEvent.getDoctorId().toString());
        MDC.put("workerId", workerId);
        try {
            processClaimedEvent(claimedEvent);
        } finally {
            MDC.remove("eventId");
            MDC.remove("doctorId");
            MDC.remove("workerId");
        }
    }

    private void processClaimedEvent(ReminderEvent claimedEvent) {
        Optional<ReminderEvent> currentEvent = outboxRepository.findById(claimedEvent.getId());
        if (currentEvent.isEmpty()) {
            logger.warn("Claimed reminder event {} no longer exists", claimedEvent.getId());
            return;
        }

        ReminderEvent event = currentEvent.get();
        if (event.getStatus() == EventStatus.SENT) {
            // The enqueue key blocks duplicate inserts; this status check blocks stale claims after delivery.
            logger.info("Skipping reminder event {} because it is already SENT", event.getId());
            return;
        }
        if (event.getStatus() != EventStatus.PROCESSING || !workerId.equals(event.getLockedBy())) {
            logger.info("Skipping reminder event {} because this worker no longer owns its lease", event.getId());
            return;
        }

        try {
            Optional<SendResult> result = notificationService.process(event, workerId, leaseSeconds);
            if (result.isEmpty()) {
                return;
            }
            if (outboxStateRepository.markSent(event, workerId, result.get().providerMessageId())) {
                logger.info("Reminder event {} sent", event.getId());
            } else {
                logger.warn("Reminder event {} was sent after its lease was lost", event.getId());
            }
        } catch (RetryableSendException failure) {
            handleRetryableFailure(event, failure);
        } catch (PermanentSendException failure) {
            moveToDeadLetter(event, failure);
        } catch (RuntimeException exception) {
            logger.error("Unexpected reminder processing failure for event {} ({})",
                    event.getId(), exception.getClass().getSimpleName());
            handleRetryableFailure(event, new RetryableSendException(
                    "INTERNAL_ERROR",
                    "Unexpected reminder processing failure",
                    exception));
        }
    }

    private void handleRetryableFailure(ReminderEvent event, RetryableSendException failure) {
        String error = failure.safeDescription();
        if (event.getAttempts() >= event.getMaxAttempts()) {
            moveToDeadLetter(event, failure);
            return;
        }

        Instant nextAttemptAt = retryService.computeNextAttemptAt(event.getAttempts());
        if (outboxStateRepository.markPending(event.getId(), workerId, nextAttemptAt, error)) {
            logger.warn("Reminder event {} will retry at {}", event.getId(), nextAttemptAt);
        } else {
            logger.warn("Could not reschedule reminder event {} because this worker no longer owns its lease",
                    event.getId());
        }
    }

    private void moveToDeadLetter(ReminderEvent event, SendFailure failure) {
        if (outboxStateRepository.moveToDeadLetter(event.getId(), workerId, failure.safeDescription())) {
            logger.error("Reminder event {} moved to dead letter ({}: {})",
                    event.getId(), failure.providerErrorCode(), failure.getMessage());
        } else {
            logger.warn("Could not dead-letter reminder event {} because this worker no longer owns its lease",
                    event.getId());
        }
    }
}
