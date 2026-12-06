package com.shubhstra.reminder.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;

import com.shubhstra.reminder.exception.ResourceNotFoundException;
import com.shubhstra.reminder.repository.DoctorIdentityRepository;

@Service
public class CurrentDoctorProvider {

    private final DoctorIdentityRepository doctorIdentityRepository;
    private final Clock clock;
    private final Duration cacheTtl;
    private final boolean allowEmailFallback;
    private final ConcurrentMap<String, CachedDoctor> doctorCache = new ConcurrentHashMap<>();

    public CurrentDoctorProvider(
            DoctorIdentityRepository doctorIdentityRepository,
            Clock clock,
            @Value("${security.doctor-cache-ttl:60s}") Duration cacheTtl,
            @Value("${security.allow-email-fallback:false}") boolean allowEmailFallback) {
        this.doctorIdentityRepository = doctorIdentityRepository;
        this.clock = clock;
        this.cacheTtl = cacheTtl;
        this.allowEmailFallback = allowEmailFallback;
    }

    /**
     * Resolves the authenticated doctor's database identity so callers can never supply a doctor ID.
     */
    public UUID currentDoctorId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)) {
            throw new BadCredentialsException("A verified JWT is required");
        }

        String subject = jwtAuthentication.getToken().getSubject();
        UUID authUserId = null;
        if (subject != null && !subject.isBlank()) {
            try {
                authUserId = UUID.fromString(subject);
            } catch (IllegalArgumentException exception) {
                if (!allowEmailFallback) {
                    throw new BadCredentialsException("The verified JWT subject is not a valid Auth user ID");
                }
            }
        }
        if (authUserId == null && !allowEmailFallback) {
            throw new BadCredentialsException("The verified JWT does not contain a valid subject");
        }

        String email = jwtAuthentication.getToken().getClaimAsString("email");
        String cacheKey;
        if (authUserId != null) {
            cacheKey = "sub:" + authUserId;
        } else if (email != null && !email.isBlank()) {
            cacheKey = "email:" + email.trim().toLowerCase(java.util.Locale.ROOT);
        } else {
            throw new BadCredentialsException("Email fallback is enabled but the verified JWT has no email");
        }

        Instant now = clock.instant();
        CachedDoctor cachedDoctor = doctorCache.get(cacheKey);
        UUID doctorId;
        if (cachedDoctor != null && cachedDoctor.expiresAt().isAfter(now)) {
            doctorId = cachedDoctor.doctorId();
        } else {
            doctorCache.remove(cacheKey);
            Optional<UUID> resolvedDoctorId = authUserId == null
                    ? Optional.empty()
                    : doctorIdentityRepository.findDoctorIdByAuthUserId(authUserId);
            if (resolvedDoctorId.isEmpty() && allowEmailFallback && email != null && !email.isBlank()) {
                resolvedDoctorId = doctorIdentityRepository.findDoctorIdByEmail(email);
            }
            doctorId = resolvedDoctorId
                    .orElseThrow(() -> new ResourceNotFoundException("No doctor account is linked to this identity"));
            doctorCache.put(cacheKey, new CachedDoctor(doctorId, now.plus(cacheTtl)));
            if (doctorCache.size() > 1000) {
                doctorCache.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
            }
        }
        MDC.put("doctorId", doctorId.toString());
        return doctorId;
    }

    private record CachedDoctor(UUID doctorId, Instant expiresAt) {
    }
}
