package com.shubhstra.reminder.repository;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import com.shubhstra.reminder.domain.NotificationType;
import com.shubhstra.reminder.domain.ReminderEvent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxStateRepositoryTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @Test
    void should_markAppointmentReminderSent_when_outboxAndAppointmentUpdatesSucceed() {
        UUID eventId = UUID.randomUUID();
        UUID appointmentId = UUID.randomUUID();
        UUID doctorId = UUID.randomUUID();
        UUID patientId = UUID.randomUUID();
        ReminderEvent event = reminderEvent(
                eventId, appointmentId, doctorId, patientId, NotificationType.APPOINTMENT_REMINDER);
        OutboxStateRepository repository = new OutboxStateRepository(jdbcTemplate);
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);

        assertThat(repository.markSent(event, "worker-1", "wamid.1")).isTrue();

        InOrder updates = inOrder(jdbcTemplate);
        updates.verify(jdbcTemplate).update(startsWith("UPDATE reminder_outbox"), any(Object[].class));
        updates.verify(jdbcTemplate).update(startsWith("UPDATE appointments"), any(Object[].class));
    }

    @Test
    void should_markPatientRecallSent_when_outboxAndPatientUpdatesSucceed() {
        ReminderEvent event = reminderEvent(
                UUID.randomUUID(), null, UUID.randomUUID(), UUID.randomUUID(), NotificationType.PATIENT_RECALL);
        OutboxStateRepository repository = new OutboxStateRepository(jdbcTemplate);
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);

        assertThat(repository.markSent(event, "worker-1", "wamid.2")).isTrue();

        InOrder updates = inOrder(jdbcTemplate);
        updates.verify(jdbcTemplate).update(startsWith("UPDATE reminder_outbox"), any(Object[].class));
        updates.verify(jdbcTemplate).update(startsWith("UPDATE patients"), any(Object[].class));
    }

    @Test
    void should_markPaymentReminderSent_withoutOtherDomainUpdate() {
        ReminderEvent event = reminderEvent(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                NotificationType.PAYMENT_REMINDER);
        OutboxStateRepository repository = new OutboxStateRepository(jdbcTemplate);
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);

        assertThat(repository.markSent(event, "worker-1", "wamid.3")).isTrue();

        org.mockito.Mockito.verify(jdbcTemplate)
                .update(startsWith("UPDATE reminder_outbox"), any(Object[].class));
        org.mockito.Mockito.verify(jdbcTemplate, org.mockito.Mockito.times(1))
                .update(anyString(), any(Object[].class));
    }

    @Test
    void should_notExtendLease_when_workerNoLongerOwnsRow() {
        OutboxStateRepository repository = new OutboxStateRepository(jdbcTemplate);
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(0);

        assertThat(repository.extendLease(UUID.randomUUID(), "worker-1", 60)).isFalse();

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).update(sqlCaptor.capture(), any(Object[].class));
        assertThat(sqlCaptor.getValue()).contains(
                "status = 'PROCESSING'", "locked_by = ?", "locked_until > now()");
    }

    @Test
    void should_notMarkSkipped_when_workerNoLongerOwnsRow() {
        OutboxStateRepository repository = new OutboxStateRepository(jdbcTemplate);
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(0);

        assertThat(repository.markSkipped(UUID.randomUUID(), "worker-1", "Appointment is cancelled")).isFalse();

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).update(sqlCaptor.capture(), any(Object[].class));
        assertThat(sqlCaptor.getValue()).contains("status = 'PROCESSING' AND locked_by = ?");
    }

    private ReminderEvent reminderEvent(
            UUID id,
            UUID appointmentId,
            UUID doctorId,
            UUID patientId,
            NotificationType type) {
        ReminderEvent event = mock(ReminderEvent.class);
        lenient().when(event.getId()).thenReturn(id);
        lenient().when(event.getAppointmentId()).thenReturn(appointmentId);
        lenient().when(event.getDoctorId()).thenReturn(doctorId);
        lenient().when(event.getPatientId()).thenReturn(patientId);
        lenient().when(event.getType()).thenReturn(type);
        return event;
    }
}
