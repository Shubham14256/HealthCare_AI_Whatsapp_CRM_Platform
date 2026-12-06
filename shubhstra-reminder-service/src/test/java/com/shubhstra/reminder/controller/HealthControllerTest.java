package com.shubhstra.reminder.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.shubhstra.reminder.security.SecurityConfig;
import com.shubhstra.reminder.service.ReminderQueryService;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = {HealthController.class, ReadinessHealthController.class, ReminderController.class},
        properties = {
                "security.jwt.secret=unit-test-secret-0123456789-abcdefgh",
                "security.jwt.issuer=https://test-project.supabase.co/auth/v1",
                "security.allowed-origins=http://localhost:3000"
        })
@Import(SecurityConfig.class)
class HealthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ReminderQueryService reminderQueryService;

    @MockitoBean
    private JdbcTemplate jdbcTemplate;

    @Test
    void should_returnOk_when_healthEndpointIsRequested() throws Exception {
        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void should_returnOk_when_readinessDatabaseCheckSucceeds() throws Exception {
        org.mockito.Mockito.when(jdbcTemplate.queryForObject("SELECT 1", Integer.class))
                .thenReturn(1);

        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void should_returnServiceUnavailable_when_readinessDatabaseCheckFails() throws Exception {
        org.mockito.Mockito.when(jdbcTemplate.queryForObject("SELECT 1", Integer.class))
                .thenThrow(new DataAccessResourceFailureException("database unavailable"));

        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("DOWN"));
    }

    @Test
    void should_returnUnauthorized_when_apiEndpointIsRequestedWithoutToken() throws Exception {
        mockMvc.perform(get("/api/v1/reminders/ping"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.path").value("/api/v1/reminders/ping"));
    }

    @Test
    void should_returnServiceVersionAndTime_when_pingEndpointHasJwt() throws Exception {
        mockMvc.perform(get("/api/v1/reminders/ping")
                        .with(jwt().jwt(token -> token.claim("email", "doctor@example.com"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.service").value("shubhstra-reminder-service"))
                .andExpect(jsonPath("$.version").value("0.1.0-SNAPSHOT"))
                .andExpect(jsonPath("$.time").isNotEmpty());
    }
}
