package com.shubhstra.reminder.service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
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

@Service
public class NotificationService {

    private static final Logger logger = LoggerFactory.getLogger(NotificationService.class);
    private static final TypeReference<List<Map<String, Object>>> COMPONENT_LIST_TYPE =
            new TypeReference<>() {
            };
    private static final Set<String> PERSONAL_DATA_KEYS = Set.of(
            "to", "phone", "phonenumber", "recipient", "patientname",
            "email", "address", "name", "clinicname", "mobile", "mobilenumber");

    private final AppointmentNotificationRepository appointmentRepository;
    private final PatientNotificationRepository patientRepository;
    private final DoctorNotificationRepository doctorRepository;
    private final OutboxStateRepository outboxStateRepository;
    private final NotificationSender notificationSender;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public NotificationService(
            AppointmentNotificationRepository appointmentRepository,
            PatientNotificationRepository patientRepository,
            DoctorNotificationRepository doctorRepository,
            OutboxStateRepository outboxStateRepository,
            NotificationSender notificationSender,
            ObjectMapper objectMapper,
            Clock clock) {
        this.appointmentRepository = appointmentRepository;
        this.patientRepository = patientRepository;
        this.doctorRepository = doctorRepository;
        this.outboxStateRepository = outboxStateRepository;
        this.notificationSender = notificationSender;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * Rehydrates private contact data at send time and renews ownership immediately before HTTP
     * delivery so the outbox payload stays non-identifying and stale workers do not send.
     */
    public Optional<SendResult> process(ReminderEvent event, String workerId, int leaseSeconds) {
        if (event.getType() == NotificationType.APPOINTMENT_REMINDER
                && shouldSkipAppointmentReminder(event, workerId)) {
            return Optional.empty();
        }

        PatientNotificationDetails patient = findPatient(event);
        DoctorNotificationDetails doctor = findDoctor(event);
        if (!StringUtils.hasText(patient.phoneNumber())) {
            throw permanent("MISSING_PATIENT_PHONE", "Patient phone number is missing");
        }

        Map<String, Object> payload = event.getPayload();
        if (payload == null) {
            throw permanent("MISSING_PAYLOAD", "Reminder payload is missing");
        }
        rejectPersonalData(payload);
        String templateName = resolveTemplateName(event.getType(), payload);
        String languageCode = valueOrDefault(
                patient.preferredLanguage(), valueOrDefault(payload, "languageCode", "en"));
        List<Map<String, Object>> components =
                buildComponents(payload, patient, doctor);
        NotificationRequest request = new NotificationRequest(
                doctor.id(),
                patient.phoneNumber(),
                templateName,
                languageCode,
                components,
                doctor.whatsappPhoneNumberId(),
                doctor.whatsappAccessToken());

        if (!outboxStateRepository.extendLease(event.getId(), workerId, leaseSeconds)) {
            logger.warn("Skipping reminder event {} because its lease could not be extended", event.getId());
            return Optional.empty();
        }
        return Optional.of(notificationSender.send(request));
    }

    private boolean shouldSkipAppointmentReminder(ReminderEvent event, String workerId) {
        if (event.getAppointmentId() == null) {
            throw permanent("MISSING_APPOINTMENT", "Appointment reminder has no appointment ID");
        }

        AppointmentNotificationDetails appointment;
        try {
            appointment = appointmentRepository.findNotificationDetails(
                    event.getAppointmentId(), event.getDoctorId(), event.getPatientId());
        } catch (EmptyResultDataAccessException exception) {
            throw permanent("MISSING_APPOINTMENT", "Appointment was not found");
        }
        if (appointment == null || appointment.appointmentTime() == null) {
            throw permanent("INVALID_APPOINTMENT", "Appointment details are incomplete");
        }

        String status = appointment.status() == null
                ? ""
                : appointment.status().toLowerCase(Locale.ROOT);
        boolean activeStatus = status.equals("pending") || status.equals("confirmed");
        if (activeStatus && !appointment.appointmentTime().isBefore(clock.instant())) {
            return false;
        }

        String reason = activeStatus ? "Appointment time has passed" : "Appointment is not pending or confirmed";
        if (outboxStateRepository.markSkipped(event.getId(), workerId, reason)) {
            logger.info("Skipping reminder event {} because {}", event.getId(), reason);
        } else {
            logger.warn("Could not mark reminder event {} SKIPPED because this worker lost its lease",
                    event.getId());
        }
        return true;
    }

    private PatientNotificationDetails findPatient(ReminderEvent event) {
        try {
            PatientNotificationDetails patient =
                    patientRepository.findNotificationDetails(event.getPatientId());
            if (patient == null) {
                throw permanent("MISSING_PATIENT", "Patient was not found");
            }
            return patient;
        } catch (EmptyResultDataAccessException exception) {
            throw permanent("MISSING_PATIENT", "Patient was not found");
        }
    }

    private DoctorNotificationDetails findDoctor(ReminderEvent event) {
        try {
            DoctorNotificationDetails doctor =
                    doctorRepository.findNotificationDetails(event.getDoctorId());
            if (doctor == null) {
                throw permanent("MISSING_DOCTOR", "Doctor was not found");
            }
            return doctor;
        } catch (EmptyResultDataAccessException exception) {
            throw permanent("MISSING_DOCTOR", "Doctor was not found");
        }
    }

    private String resolveTemplateName(NotificationType type, Map<String, Object> payload) {
        String expectedTemplate = switch (type) {
            case APPOINTMENT_REMINDER -> "appointment_reminder";
            case PAYMENT_REMINDER -> "payment_reminder";
            case PATIENT_RECALL -> "checkup_recall";
        };
        String configuredTemplate = valueOrDefault(payload, "templateName", "");
        if (!expectedTemplate.equals(configuredTemplate)) {
            throw permanent("TEMPLATE_TYPE_MISMATCH", "Reminder template does not match its event type");
        }
        return configuredTemplate;
    }

    private List<Map<String, Object>> buildComponents(
            Map<String, Object> payload,
            PatientNotificationDetails patient,
            DoctorNotificationDetails doctor) {
        Object rawComponents = payload.get("components");
        if (!(rawComponents instanceof List<?> rawList) || rawList.isEmpty()) {
            throw permanent("MISSING_COMPONENTS", "Reminder payload has no template components");
        }

        List<Map<String, Object>> sourceComponents;
        try {
            sourceComponents = objectMapper.convertValue(rawList, COMPONENT_LIST_TYPE);
        } catch (IllegalArgumentException exception) {
            throw permanent("INVALID_COMPONENTS", "Reminder template components are invalid", exception);
        }

        String patientName = valueOrDefault(patient.name(), "Patient");
        String clinicName = StringUtils.hasText(doctor.clinicName())
                ? doctor.clinicName()
                : "Dr. " + valueOrDefault(doctor.name(), "Doctor") + "'s Clinic";
        boolean foundPatientPlaceholder = false;
        boolean foundClinicPlaceholder = false;
        boolean foundBody = false;
        List<Map<String, Object>> components = new ArrayList<>(sourceComponents.size());

        for (Map<String, Object> sourceComponent : sourceComponents) {
            if (sourceComponent == null || !StringUtils.hasText(stringValue(sourceComponent.get("type")))) {
                throw permanent("INVALID_COMPONENTS", "Reminder template component is invalid");
            }
            Map<String, Object> component = new LinkedHashMap<>(sourceComponent);
            if ("body".equals(component.get("type"))) {
                foundBody = true;
                Object rawParameters = component.get("parameters");
                if (!(rawParameters instanceof List<?> parameterList) || parameterList.isEmpty()) {
                    throw permanent("MISSING_COMPONENTS", "Reminder template body has no parameters");
                }

                List<Map<String, Object>> parameters;
                try {
                    parameters = objectMapper.convertValue(parameterList, COMPONENT_LIST_TYPE);
                } catch (IllegalArgumentException exception) {
                    throw permanent("INVALID_COMPONENTS", "Reminder template parameters are invalid", exception);
                }
                for (Map<String, Object> parameter : parameters) {
                    if (parameter == null || !(parameter.get("text") instanceof String text)) {
                        throw permanent("INVALID_COMPONENTS", "Reminder template parameter text is invalid");
                    }
                    foundPatientPlaceholder |= text.contains("{{patientName}}");
                    foundClinicPlaceholder |= text.contains("{{clinicName}}");
                    parameter.put("text", text
                            .replace("{{patientName}}", patientName)
                            .replace("{{clinicName}}", clinicName));
                }
                component.put("parameters", parameters);
            }
            components.add(component);
        }

        if (!foundBody || !foundPatientPlaceholder || !foundClinicPlaceholder) {
            throw permanent("MISSING_PLACEHOLDERS",
                    "Reminder components must include patientName and clinicName placeholders");
        }
        return components;
    }

    private void rejectPersonalData(Object value) {
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() instanceof String key) {
                    String normalizedKey = key.replaceAll("[^A-Za-z]", "").toLowerCase(Locale.ROOT);
                    if (PERSONAL_DATA_KEYS.contains(normalizedKey)
                            || normalizedKey.equals("patientphonenumber")) {
                        throw permanent("PERSONAL_DATA_IN_PAYLOAD", "Reminder payload contains personal data");
                    }
                }
                rejectPersonalData(entry.getValue());
            }
        } else if (value instanceof List<?> list) {
            list.forEach(this::rejectPersonalData);
        }
    }

    private String valueOrDefault(Map<String, Object> values, String key, String defaultValue) {
        Object value = values.get(key);
        return value instanceof String text && StringUtils.hasText(text) ? text : defaultValue;
    }

    private String valueOrDefault(String value, String defaultValue) {
        return StringUtils.hasText(value) ? value : defaultValue;
    }

    private String stringValue(Object value) {
        return value instanceof String text ? text : null;
    }

    private PermanentSendException permanent(String code, String message) {
        return new PermanentSendException(code, message);
    }

    private PermanentSendException permanent(String code, String message, Throwable cause) {
        return new PermanentSendException(code, message, cause);
    }
}
