package com.shubhstra.reminder.service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.EmptyResultDataAccessException;

import com.shubhstra.reminder.domain.NotificationType;
import com.shubhstra.reminder.domain.ReminderEvent;
import com.shubhstra.reminder.notification.NotificationRequest;
import com.shubhstra.reminder.notification.NotificationSender;
import com.shubhstra.reminder.notification.PermanentSendException;
import com.shubhstra.reminder.notification.SendResult;
import com.shubhstra.reminder.repository.AppointmentNotificationDetails;
import com.shubhstra.reminder.repository.AppointmentNotificationRepository;
import com.shubhstra.reminder.repository.DoctorNotificationDetails;
import com.shubhstra.reminder.repository.DoctorNotificationRepository;
import com.shubhstra.reminder.repository.OutboxStateRepository;
import com.shubhstra.reminder.repository.PatientNotificationDetails;
import com.shubhstra.reminder.repository.PatientNotificationRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID PATIENT_ID = UUID.randomUUID();
    private static final UUID DOCTOR_ID = UUID.randomUUID();
    private static final UUID APPOINTMENT_ID = UUID.randomUUID();
    private static final String WORKER_ID = "worker-test";
    private static final Instant NOW = Instant.parse("2026-12-05T16:00:00Z");
    private static final SendResult SEND_RESULT = new SendResult("wamid.test");

    @Mock
    private AppointmentNotificationRepository appointmentRepository;

    @Mock
    private PatientNotificationRepository patientRepository;

    @Mock
    private DoctorNotificationRepository doctorRepository;

    @Mock
    private OutboxStateRepository outboxStateRepository;

    @Mock
    private NotificationSender notificationSender;

    private NotificationService notificationService;

    @BeforeEach
    void setUp() {
        notificationService = new NotificationService(
                appointmentRepository,
                patientRepository,
                doctorRepository,
                outboxStateRepository,
                notificationSender,
                new ObjectMapper(),
                Clock.fixed(NOW, ZoneOffset.UTC));
        lenient().when(patientRepository.findNotificationDetails(PATIENT_ID))
                .thenReturn(new PatientNotificationDetails(PATIENT_ID, "15551234567", "Asha", "mr"));
        lenient().when(doctorRepository.findNotificationDetails(DOCTOR_ID))
                .thenReturn(new DoctorNotificationDetails(
                        DOCTOR_ID, "Dr. Rao", "Rao Clinic", "phone-id", "doctor-token"));
        lenient().when(appointmentRepository.findNotificationDetails(APPOINTMENT_ID, DOCTOR_ID, PATIENT_ID))
                .thenReturn(new AppointmentNotificationDetails(
                        APPOINTMENT_ID, "pending", NOW.plusSeconds(3600)));
        lenient().when(outboxStateRepository.extendLease(EVENT_ID, WORKER_ID, 60)).thenReturn(true);
        lenient().when(notificationSender.send(any())).thenReturn(SEND_RESULT);
    }

    @ParameterizedTest
    @EnumSource(NotificationType.class)
    void should_resolveNamedPlaceholders_when_processingEachNotificationType(NotificationType type) {
        ReminderEvent event = reminderEvent(type, payload(type, componentsWithNamedPlaceholders()));

        Optional<SendResult> result = notificationService.process(event, WORKER_ID, 60);

        ArgumentCaptor<NotificationRequest> requestCaptor = ArgumentCaptor.forClass(NotificationRequest.class);
        verify(notificationSender).send(requestCaptor.capture());
        NotificationRequest request = requestCaptor.getValue();
        assertThat(result).contains(SEND_RESULT);
        assertThat(request.recipient()).isEqualTo("15551234567");
        assertThat(request.templateName()).isEqualTo(templateName(type));
        assertThat(request.languageCode()).isEqualTo("mr");
        List<?> parameters = (List<?>) request.components().get(0).get("parameters");
        assertThat(((Map<?, ?>) parameters.get(0)).get("text")).isEqualTo("Asha");
        assertThat(((Map<?, ?>) parameters.get(1)).get("text")).isEqualTo("tomorrow at 9");
        assertThat(((Map<?, ?>) parameters.get(2)).get("text")).isEqualTo("Rao Clinic");

        InOrder sendOrder = inOrder(outboxStateRepository, notificationSender);
        sendOrder.verify(outboxStateRepository).extendLease(EVENT_ID, WORKER_ID, 60);
        sendOrder.verify(notificationSender).send(any());
    }

    @Test
    void should_throwPermanentFailure_when_patientPhoneIsMissing() {
        when(patientRepository.findNotificationDetails(PATIENT_ID))
                .thenReturn(new PatientNotificationDetails(PATIENT_ID, "  ", "Asha", "en"));

        assertThatThrownBy(() -> notificationService.process(
                reminderEvent(NotificationType.PAYMENT_REMINDER,
                        payload(NotificationType.PAYMENT_REMINDER, componentsWithNamedPlaceholders())),
                WORKER_ID,
                60))
                .isInstanceOf(PermanentSendException.class)
                .hasMessageContaining("Patient phone number is missing");
        verify(notificationSender, never()).send(any());
    }

    @Test
    void should_throwPermanentFailure_when_templateDoesNotMatchEventType() {
        Map<String, Object> payload = Map.of(
                "templateName", "checkup_recall",
                "components", componentsWithNamedPlaceholders());

        assertThatThrownBy(() -> notificationService.process(
                reminderEvent(NotificationType.PAYMENT_REMINDER, payload), WORKER_ID, 60))
                .isInstanceOf(PermanentSendException.class)
                .hasMessageContaining("does not match");
    }

    @Test
    void should_throwPermanentFailure_when_templateComponentsAreMissing() {
        assertThatThrownBy(() -> notificationService.process(
                reminderEvent(NotificationType.APPOINTMENT_REMINDER,
                        Map.of("templateName", "appointment_reminder")),
                WORKER_ID,
                60))
                .isInstanceOf(PermanentSendException.class)
                .hasMessageContaining("no template components");
    }

    @Test
    void should_throwPermanentFailure_when_patientIsMissing() {
        when(patientRepository.findNotificationDetails(PATIENT_ID))
                .thenThrow(new EmptyResultDataAccessException(1));

        assertThatThrownBy(() -> notificationService.process(
                reminderEvent(NotificationType.PATIENT_RECALL,
                        payload(NotificationType.PATIENT_RECALL, componentsWithNamedPlaceholders())),
                WORKER_ID,
                60))
                .isInstanceOf(PermanentSendException.class)
                .hasMessageContaining("Patient was not found");
    }

    @Test
    void should_throwPermanentFailure_when_doctorIsMissing() {
        when(doctorRepository.findNotificationDetails(DOCTOR_ID))
                .thenThrow(new EmptyResultDataAccessException(1));

        assertThatThrownBy(() -> notificationService.process(
                reminderEvent(NotificationType.PATIENT_RECALL,
                        payload(NotificationType.PATIENT_RECALL, componentsWithNamedPlaceholders())),
                WORKER_ID,
                60))
                .isInstanceOf(PermanentSendException.class)
                .hasMessageContaining("Doctor was not found");
    }

    @Test
    void should_throwPermanentFailure_when_payloadContainsPhoneNumber() {
        Map<String, Object> payload = Map.of(
                "templateName", "payment_reminder",
                "to", "15559998888",
                "components", componentsWithNamedPlaceholders());

        assertThatThrownBy(() -> notificationService.process(
                reminderEvent(NotificationType.PAYMENT_REMINDER, payload), WORKER_ID, 60))
                .isInstanceOf(PermanentSendException.class)
                .hasMessageContaining("personal data");
        verify(notificationSender, never()).send(any());
    }

    @Test
    void should_throwPermanentFailure_when_payloadContainsPatientName() {
        Map<String, Object> payload = Map.of(
                "templateName", "payment_reminder",
                "patientName", "Asha",
                "components", componentsWithNamedPlaceholders());

        assertThatThrownBy(() -> notificationService.process(
                reminderEvent(NotificationType.PAYMENT_REMINDER, payload), WORKER_ID, 60))
                .isInstanceOf(PermanentSendException.class)
                .hasMessageContaining("personal data");
    }

    @Test
    void should_markAppointmentReminderSkipped_when_appointmentIsCancelled() {
        when(appointmentRepository.findNotificationDetails(APPOINTMENT_ID, DOCTOR_ID, PATIENT_ID))
                .thenReturn(new AppointmentNotificationDetails(
                        APPOINTMENT_ID, "cancelled", NOW.plusSeconds(3600)));
        when(outboxStateRepository.markSkipped(
                EVENT_ID, WORKER_ID, "Appointment is not pending or confirmed")).thenReturn(true);

        Optional<SendResult> result = notificationService.process(
                reminderEvent(NotificationType.APPOINTMENT_REMINDER,
                        payload(NotificationType.APPOINTMENT_REMINDER, componentsWithNamedPlaceholders())),
                WORKER_ID,
                60);

        assertThat(result).isEmpty();
        verify(outboxStateRepository).markSkipped(
                EVENT_ID, WORKER_ID, "Appointment is not pending or confirmed");
        verify(patientRepository, never()).findNotificationDetails(PATIENT_ID);
        verify(notificationSender, never()).send(any());
    }

    @Test
    void should_markAppointmentReminderSkipped_when_appointmentTimeHasPassed() {
        when(appointmentRepository.findNotificationDetails(APPOINTMENT_ID, DOCTOR_ID, PATIENT_ID))
                .thenReturn(new AppointmentNotificationDetails(APPOINTMENT_ID, "confirmed", NOW.minusSeconds(1)));
        when(outboxStateRepository.markSkipped(
                EVENT_ID, WORKER_ID, "Appointment time has passed")).thenReturn(true);

        Optional<SendResult> result = notificationService.process(
                reminderEvent(NotificationType.APPOINTMENT_REMINDER,
                        payload(NotificationType.APPOINTMENT_REMINDER, componentsWithNamedPlaceholders())),
                WORKER_ID,
                60);

        assertThat(result).isEmpty();
        verify(outboxStateRepository).markSkipped(EVENT_ID, WORKER_ID, "Appointment time has passed");
        verify(notificationSender, never()).send(any());
    }

    @Test
    void should_send_when_appointmentIsConfirmedAndFuture() {
        when(appointmentRepository.findNotificationDetails(APPOINTMENT_ID, DOCTOR_ID, PATIENT_ID))
                .thenReturn(new AppointmentNotificationDetails(
                        APPOINTMENT_ID, "confirmed", NOW.plusSeconds(1)));

        Optional<SendResult> result = notificationService.process(
                reminderEvent(NotificationType.APPOINTMENT_REMINDER,
                        payload(NotificationType.APPOINTMENT_REMINDER, componentsWithNamedPlaceholders())),
                WORKER_ID,
                60);

        assertThat(result).contains(SEND_RESULT);
        verify(outboxStateRepository, never()).markSkipped(any(), any(), any());
        verify(notificationSender).send(any());
    }

    @Test
    void should_throwPermanentFailure_when_appointmentDoesNotExist() {
        when(appointmentRepository.findNotificationDetails(APPOINTMENT_ID, DOCTOR_ID, PATIENT_ID))
                .thenThrow(new EmptyResultDataAccessException(1));

        assertThatThrownBy(() -> notificationService.process(
                reminderEvent(NotificationType.APPOINTMENT_REMINDER,
                        payload(NotificationType.APPOINTMENT_REMINDER, componentsWithNamedPlaceholders())),
                WORKER_ID,
                60))
                .isInstanceOf(PermanentSendException.class)
                .hasMessageContaining("Appointment was not found");
    }

    @Test
    void should_skipSend_when_leaseExtensionFindsNoOwnedRow() {
        when(outboxStateRepository.extendLease(EVENT_ID, WORKER_ID, 60)).thenReturn(false);

        Optional<SendResult> result = notificationService.process(
                reminderEvent(NotificationType.PAYMENT_REMINDER,
                        payload(NotificationType.PAYMENT_REMINDER, componentsWithNamedPlaceholders())),
                WORKER_ID,
                60);

        assertThat(result).isEmpty();
        verify(notificationSender, never()).send(any());
    }

    private ReminderEvent reminderEvent(NotificationType type, Map<String, Object> payload) {
        ReminderEvent event = org.mockito.Mockito.mock(ReminderEvent.class);
        lenient().when(event.getId()).thenReturn(EVENT_ID);
        lenient().when(event.getType()).thenReturn(type);
        lenient().when(event.getDoctorId()).thenReturn(DOCTOR_ID);
        lenient().when(event.getPatientId()).thenReturn(PATIENT_ID);
        lenient().when(event.getAppointmentId()).thenReturn(
                type == NotificationType.PATIENT_RECALL ? null : APPOINTMENT_ID);
        lenient().when(event.getPayload()).thenReturn(payload);
        return event;
    }

    private Map<String, Object> payload(NotificationType type, List<Map<String, Object>> components) {
        return Map.of(
                "templateName", templateName(type),
                "languageCode", "en",
                "components", components);
    }

    private List<Map<String, Object>> componentsWithNamedPlaceholders() {
        return List.of(Map.of(
                "type", "body",
                "parameters", List.of(
                        Map.of("type", "text", "text", "{{patientName}}"),
                        Map.of("type", "text", "text", "tomorrow at 9"),
                        Map.of("type", "text", "text", "{{clinicName}}"))));
    }

    private String templateName(NotificationType type) {
        return switch (type) {
            case APPOINTMENT_REMINDER -> "appointment_reminder";
            case PAYMENT_REMINDER -> "payment_reminder";
            case PATIENT_RECALL -> "checkup_recall";
        };
    }
}
