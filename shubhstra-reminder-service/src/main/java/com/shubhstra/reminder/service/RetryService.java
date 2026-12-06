package com.shubhstra.reminder.service;

import java.time.Clock;
import java.time.Instant;
import java.util.Random;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class RetryService {

    private static final double JITTER_FRACTION = 0.20;

    private final long baseSeconds;
    private final long capSeconds;
    private final Clock clock;
    private final Random random;

    public RetryService(
            @Value("${retry.base-seconds:30}") long baseSeconds,
            @Value("${retry.cap-seconds:3600}") long capSeconds,
            Clock clock,
            Random random) {
        if (baseSeconds <= 0 || capSeconds < baseSeconds) {
            throw new IllegalArgumentException("Retry cap must be at least the positive retry base");
        }
        this.baseSeconds = baseSeconds;
        this.capSeconds = capSeconds;
        this.clock = clock;
        this.random = random;
    }

    /**
     * Spreads retries over time so a provider outage does not cause every worker to retry together.
     */
    public Instant computeNextAttemptAt(int attempts) {
        if (attempts < 1) {
            throw new IllegalArgumentException("Attempt count must be at least one");
        }

        double exponentialDelay = baseSeconds * Math.pow(2, attempts - 1);
        double cappedDelay = Math.min(capSeconds, exponentialDelay);
        double jitteredDelay = cappedDelay
                * (1 + random.nextDouble(-JITTER_FRACTION, JITTER_FRACTION));
        long delayMillis = Math.round(Math.min(capSeconds, jitteredDelay) * 1_000);

        return clock.instant().plusMillis(delayMillis);
    }
}
