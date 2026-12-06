package com.shubhstra.reminder.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.shubhstra.reminder.exception.ResourceNotFoundException;
import com.shubhstra.reminder.repository.DoctorIdentityRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyString;

@ExtendWith(MockitoExtension.class)
class CurrentDoctorProviderTest {

    private static final UUID AUTH_USER_ID =
            UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
    private static final UUID DOCTOR_ID =
            UUID.fromString("223e4567-e89b-12d3-a456-426614174000");

    @Mock
    private DoctorIdentityRepository doctorIdentityRepository;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    @Test
    void should_resolveDoctorBySubject_when_authUserIdIsLinked() {
        when(doctorIdentityRepository.findDoctorIdByAuthUserId(AUTH_USER_ID))
                .thenReturn(Optional.of(DOCTOR_ID));
        authenticate(AUTH_USER_ID.toString(), "doctor@example.com");

        UUID result = provider(false).currentDoctorId();

        assertThat(result).isEqualTo(DOCTOR_ID);
        verify(doctorIdentityRepository).findDoctorIdByAuthUserId(AUTH_USER_ID);
        verify(doctorIdentityRepository, never()).findDoctorIdByEmail(anyString());
    }

    @Test
    void should_notResolveByEmail_when_fallbackIsDisabled() {
        when(doctorIdentityRepository.findDoctorIdByAuthUserId(AUTH_USER_ID))
                .thenReturn(Optional.empty());
        authenticate(AUTH_USER_ID.toString(), "doctor@example.com");

        assertThatThrownBy(() -> provider(false).currentDoctorId())
                .isInstanceOf(ResourceNotFoundException.class);

        verify(doctorIdentityRepository, never()).findDoctorIdByEmail(anyString());
    }

    @Test
    void should_resolveByEmail_when_fallbackIsEnabledAndSubjectHasNoDoctor() {
        when(doctorIdentityRepository.findDoctorIdByAuthUserId(AUTH_USER_ID))
                .thenReturn(Optional.empty());
        when(doctorIdentityRepository.findDoctorIdByEmail("doctor@example.com"))
                .thenReturn(Optional.of(DOCTOR_ID));
        authenticate(AUTH_USER_ID.toString(), "doctor@example.com");

        UUID result = provider(true).currentDoctorId();

        assertThat(result).isEqualTo(DOCTOR_ID);
        verify(doctorIdentityRepository).findDoctorIdByEmail("doctor@example.com");
    }

    @Test
    void should_rejectMissingSubject_when_emailFallbackIsDisabled() {
        authenticate(null, "doctor@example.com");

        assertThatThrownBy(() -> provider(false).currentDoctorId())
                .isInstanceOf(BadCredentialsException.class);

        verify(doctorIdentityRepository, never()).findDoctorIdByEmail(anyString());
    }

    private CurrentDoctorProvider provider(boolean allowEmailFallback) {
        Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
        return new CurrentDoctorProvider(
                doctorIdentityRepository, clock, Duration.ofSeconds(60), allowEmailFallback);
    }

    private void authenticate(String subject, String email) {
        Jwt.Builder builder = Jwt.withTokenValue("verified-test-token")
                .header("alg", "RS256")
                .issuedAt(Instant.parse("2026-01-01T00:00:00Z"))
                .expiresAt(Instant.parse("2026-01-01T00:05:00Z"));
        if (subject != null) {
            builder.subject(subject);
        }
        if (email != null) {
            builder.claim("email", email);
        }
        JwtAuthenticationToken authentication = new JwtAuthenticationToken(builder.build());
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }
}
