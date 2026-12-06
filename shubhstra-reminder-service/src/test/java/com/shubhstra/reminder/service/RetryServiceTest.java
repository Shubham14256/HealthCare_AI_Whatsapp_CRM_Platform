package com.shubhstra.reminder.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Random;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RetryServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-04T17:00:00Z");
    private Clock clock;

    @BeforeEach
    void setUp() {
        clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
    }

    @Test
    void should_increaseBackoff_when_attemptCountIncreases() {
        RetryService retryService = new RetryService(30, 3600, clock, new Random(7));

        Instant firstAttempt = retryService.computeNextAttemptAt(1);
        Instant secondAttempt = retryService.computeNextAttemptAt(2);

        assertThat(secondAttempt).isAfter(firstAttempt);
    }

    @Test
    void should_respectConfiguredCap_when_backoffGrowsBeyondCap() {
        RetryService retryService = new RetryService(30, 120, clock, new Random(3));

        Duration delay = Duration.between(FIXED_NOW, retryService.computeNextAttemptAt(20));

        assertThat(delay).isLessThanOrEqualTo(Duration.ofSeconds(120));
    }

    @Test
    void should_applyTwentyPercentJitter_when_computingBackoff() {
        RetryService retryService = new RetryService(30, 3600, clock, new Random(0));

        Duration delay = Duration.between(FIXED_NOW, retryService.computeNextAttemptAt(1));

        assertThat(delay).isBetween(Duration.ofSeconds(24), Duration.ofSeconds(36));
    }
}
