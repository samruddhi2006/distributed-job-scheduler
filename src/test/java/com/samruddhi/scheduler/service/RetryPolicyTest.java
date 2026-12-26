package com.samruddhi.scheduler.service;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

class RetryPolicyTest {

    private final RetryPolicy policy = new RetryPolicy(60, 3600);

    @Test
    void boundDoublesUntilCap() {
        assertEquals(60, policy.boundSeconds(0));
        assertEquals(120, policy.boundSeconds(1));
        assertEquals(240, policy.boundSeconds(2));
        assertEquals(3600, policy.boundSeconds(10));
        assertEquals(3600, policy.boundSeconds(100));
    }

    @Test
    void sampledDelayNeverExceedsCap() {
        for (int n = 0; n < 12; n++) {
            for (int i = 0; i < 200; i++) {
                Duration d = policy.nextDelay(n);
                assertFalse(d.isNegative());
                assertTrue(d.getSeconds() <= 3600,
                        "delay " + d + " exceeds cap for n=" + n);
                assertTrue(d.getSeconds() <= policy.boundSeconds(n));
            }
        }
    }

    @Test
    void negativeIndexTreatedAsZero() {
        assertEquals(policy.boundSeconds(0), policy.boundSeconds(-5));
    }

    @Test
    void perJobBaseOverridesGlobalBase() {
        assertEquals(5, policy.boundSeconds(0, 5));
        assertEquals(10, policy.boundSeconds(1, 5));
        assertEquals(3600, policy.boundSeconds(20, 5));
        assertEquals(policy.boundSeconds(2), policy.boundSeconds(2, 60));
    }

    @Test
    void perJobDelaysStayWithinJobBound() {
        for (int i = 0; i < 200; i++) {
            long seconds = policy.nextDelay(3, 5).getSeconds();
            assertTrue(seconds >= 0 && seconds <= 40, "delay out of job bound: " + seconds);
        }
    }

    @Test
    void configurableMultiplierAndJitterAreDeterministic() {
        Clock fixed = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
        RetryPolicy custom = new RetryPolicy(60, 500, 1.5, 100, fixed, () -> 0.5);

        assertEquals(60, custom.boundSeconds(0));
        assertEquals(90, custom.boundSeconds(1));
        assertEquals(135, custom.boundSeconds(2));
        assertEquals(203, custom.boundSeconds(3));
        assertEquals(500, custom.boundSeconds(100));

        RetryPolicy.Schedule schedule = custom.schedule(0);
        assertEquals(30, schedule.delaySeconds());
        assertEquals(LocalDateTime.of(2026, 1, 1, 0, 0, 30), schedule.nextAttemptAt());
    }

    @Test
    void zeroJitterIsDeterministicAndFiftyPercentSplitsBound() {
        Clock fixed = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
        RetryPolicy noJitter = new RetryPolicy(60, 3600, 2.0, 0, fixed, () -> 0.99);
        assertEquals(60, noJitter.schedule(0).delaySeconds());
        assertEquals(120, noJitter.schedule(1).delaySeconds());

        RetryPolicy halfJitter = new RetryPolicy(60, 3600, 2.0, 50, fixed, () -> 0.5);
        assertEquals(45, halfJitter.schedule(0).delaySeconds());
    }

    @Test
    void extremeDelayClampsDeadlineInsteadOfOverflowing() {
        Clock fixed = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
        RetryPolicy extreme = new RetryPolicy(Long.MAX_VALUE, Long.MAX_VALUE, 1.0, 0, fixed, () -> 0.0);

        RetryPolicy.Schedule schedule = extreme.schedule(0);

        assertEquals(Long.MAX_VALUE, schedule.delaySeconds());
        assertEquals(LocalDateTime.MAX, schedule.nextAttemptAt());
    }
}
