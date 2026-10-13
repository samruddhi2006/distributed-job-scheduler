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

    /** Zero-based retry index -> capped exponential bound. */
    public long boundSeconds(int zeroBasedRetryIndex) {
        int n = Math.max(0, zeroBasedRetryIndex);
        // Saturating multiply to avoid overflow for large n.
        long bound = baseDelaySeconds;
        for (int i = 0; i < n && bound < maxDelaySeconds; i++) {
            bound = Math.min(maxDelaySeconds, bound * 2);
        }
        return Math.min(maxDelaySeconds, bound);
    }

    /** Full-jitter sample in [0, bound]. Never exceeds maxDelaySeconds. */
    public Duration nextDelay(int zeroBasedRetryIndex) {
        long bound = boundSeconds(zeroBasedRetryIndex);
        long sampled = bound <= 0 ? 0 : ThreadLocalRandom.current().nextLong(bound + 1);
        return Duration.ofSeconds(sampled);
    }

    public LocalDateTime nextAttemptAt(int zeroBasedRetryIndex) {
        return LocalDateTime.now().plus(nextDelay(zeroBasedRetryIndex));
    }
}
