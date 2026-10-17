package com.samruddhi.scheduler.service;

import org.junit.jupiter.api.Test;

import java.time.Duration;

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
}
