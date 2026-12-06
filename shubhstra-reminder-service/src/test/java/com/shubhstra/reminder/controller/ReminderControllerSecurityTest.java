package com.shubhstra.reminder.controller;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.shubhstra.reminder.domain.EventStatus;
import com.shubhstra.reminder.exception.GlobalExceptionHandler;
import com.shubhstra.reminder.repository.DeadLetterRepository;
import com.shubhstra.reminder.repository.OutboxRepository;
import com.shubhstra.reminder.repository.OutboxStateRepository;
import com.shubhstra.reminder.security.CurrentDoctorProvider;
import com.shubhstra.reminder.security.SecurityConfig;
import com.shubhstra.reminder.service.ReminderQueryService;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = ReminderController.class,
        properties = {
                "security.jwt.secret=unit-test-secret-0123456789-abcdefgh",
                "security.jwt.issuer=https://test-project.supabase.co/auth/v1",
                "security.allowed-origins=http://localhost:3000"
        })
@Import({SecurityConfig.class, GlobalExceptionHandler.class, ReminderQueryService.class})
class ReminderControllerSecurityTest {

    private static final UUID DOCTOR_A = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
    private static final UUID DOCTOR_B_EVENT =
            UUID.fromString("223e4567-e89b-12d3-a456-426614174000");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CurrentDoctorProvider currentDoctorProvider;

    @MockitoBean
    private OutboxRepository outboxRepository;

    @MockitoBean
    private OutboxStateRepository outboxStateRepository;

    @MockitoBean
    private DeadLetterRepository deadLetterRepository;

    @BeforeEach
    void setUp() {
        when(currentDoctorProvider.currentDoctorId()).thenReturn(DOCTOR_A);
    }

    @Test
    void should_listOnlyCurrentDoctorEvents_when_remindersAreRequested() throws Exception {
        when(outboxRepository.findAllByDoctorIdOrderByCreatedAtDesc(eq(DOCTOR_A), any(Pageable.class)))
                .thenReturn(Page.empty());

        mockMvc.perform(get("/api/v1/reminders")
                        .param("page", "0")
                        .param("size", "20")
                        .with(jwt().jwt(token -> token.claim("email", "doctor-a@example.com"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.items").isEmpty());

        verify(outboxRepository).findAllByDoctorIdOrderByCreatedAtDesc(eq(DOCTOR_A), any(Pageable.class));
    }

    @Test
    void should_listOnlyCurrentDoctorDeadLetters_when_deadLettersAreRequested() throws Exception {
        when(deadLetterRepository.findByDoctorId(eq(DOCTOR_A), any(Pageable.class))).thenReturn(Page.empty());

        mockMvc.perform(get("/api/v1/reminders/dead-letter")
                        .with(jwt().jwt(token -> token.claim("email", "doctor-a@example.com"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.items").isEmpty());

        verify(deadLetterRepository).findByDoctorId(eq(DOCTOR_A), any(Pageable.class));
    }

    @Test
    void should_returnNotFound_when_doctorARetriesDoctorBEvent() throws Exception {
        when(outboxStateRepository.retryForDoctor(DOCTOR_B_EVENT, DOCTOR_A)).thenReturn(0);
        when(outboxStateRepository.findStatusForDoctor(DOCTOR_B_EVENT, DOCTOR_A)).thenReturn(Optional.empty());

        mockMvc.perform(post("/api/v1/reminders/{id}/retry", DOCTOR_B_EVENT)
                        .with(jwt().jwt(token -> token.claim("email", "doctor-a@example.com"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        verify(outboxStateRepository).retryForDoctor(DOCTOR_B_EVENT, DOCTOR_A);
        verify(outboxStateRepository).findStatusForDoctor(DOCTOR_B_EVENT, DOCTOR_A);
    }

    @Test
    void should_resetOwnDeadEvent_when_retryIsRequested() throws Exception {
        UUID ownEventId = UUID.fromString("323e4567-e89b-12d3-a456-426614174000");
        when(outboxStateRepository.retryForDoctor(ownEventId, DOCTOR_A)).thenReturn(1);

        mockMvc.perform(post("/api/v1/reminders/{id}/retry", ownEventId)
                        .with(jwt().jwt(token -> token.claim("email", "doctor-a@example.com"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ownEventId.toString()))
                .andExpect(jsonPath("$.status").value(EventStatus.PENDING.name()));

        verify(outboxStateRepository, never()).findStatusForDoctor(any(UUID.class), any(UUID.class));
    }

    @Test
    void should_denyActuatorInfo_when_authenticatedClientRequestsIt() throws Exception {
        mockMvc.perform(get("/actuator/info")
                        .with(jwt().jwt(token -> token.claim("email", "doctor-a@example.com"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN"));
    }
}
