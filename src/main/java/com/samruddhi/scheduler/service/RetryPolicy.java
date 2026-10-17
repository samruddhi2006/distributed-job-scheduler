package com.samruddhi.scheduler.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Full-jitter exponential backoff with cap applied to the FINAL value (I3).
 * d_n = min(maxDelay, base * 2^n); delay ~ U(0, d_n).
 * n is zero-based (first retry -> n=0). Persisted via JobRun.nextAttemptAt.
 */
@Component
public class RetryPolicy {

    private static final Logger log = LoggerFactory.getLogger(RetryPolicy.class);

    private final long baseDelaySeconds;
    private final long maxDelaySeconds;

    public RetryPolicy(
            @Value("${retry.base-delay-seconds:60}") long baseDelaySeconds,
            @Value("${retry.max-delay-seconds:3600}") long maxDelaySeconds) {
        this.baseDelaySeconds = Math.max(1, baseDelaySeconds);
        this.maxDelaySeconds = Math.max(1, maxDelaySeconds);
    }

    /** Zero-based retry index -> capped exponential bound with the configured base. */
    public long boundSeconds(int zeroBasedRetryIndex) {
        return boundSeconds(zeroBasedRetryIndex, baseDelaySeconds);
    }

    /** Same bound with an explicit per-job base delay (falls back to configured base for null/invalid). */
    public long boundSeconds(int zeroBasedRetryIndex, long baseDelay) {
        int n = Math.max(0, zeroBasedRetryIndex);
        long base = Math.max(1, baseDelay);
        // Saturating multiply to avoid overflow for large n.
        long bound = base;
        for (int i = 0; i < n && bound < maxDelaySeconds; i++) {
            bound = Math.min(maxDelaySeconds, bound * 2);
        }
        return Math.min(maxDelaySeconds, bound);
    }

    /** Full-jitter sample in [0, bound]. Never exceeds maxDelaySeconds. */
    public Duration nextDelay(int zeroBasedRetryIndex) {
        return nextDelay(zeroBasedRetryIndex, baseDelaySeconds);
    }

    /** Full-jitter sample with an explicit per-job base delay. */
    public Duration nextDelay(int zeroBasedRetryIndex, long baseDelay) {
        long bound = boundSeconds(zeroBasedRetryIndex, baseDelay);
        long sampled = bound <= 0 ? 0 : ThreadLocalRandom.current().nextLong(bound + 1);
        return Duration.ofSeconds(sampled);
    }

    public LocalDateTime nextAttemptAt(int zeroBasedRetryIndex) {
        return LocalDateTime.now().plus(nextDelay(zeroBasedRetryIndex));
    }

    public LocalDateTime nextAttemptAt(int zeroBasedRetryIndex, long baseDelay) {
        return LocalDateTime.now().plus(nextDelay(zeroBasedRetryIndex, baseDelay));
    }

    public long getBaseDelaySeconds() {
        return baseDelaySeconds;
    }
}
