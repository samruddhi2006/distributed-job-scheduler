package com.samruddhi.scheduler.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;

/**
 * Capped exponential backoff with configurable multiplier and jitter.
 * {@code bound_n = min(maxDelay, base * multiplier^n)} (n is zero-based, first
 * retry -> n=0). Jitter is the randomized fraction of that bound:
 * {@code delay = bound*(1-j) + U(0, bound*j)}; 100% (default) is full jitter
 * and 0% is a deterministic capped exponential delay. Persisted via
 * JobRun.nextAttemptAt. Saturated arithmetic prevents overflow for large n.
 */
@Component
public class RetryPolicy {

    private static final Logger log = LoggerFactory.getLogger(RetryPolicy.class);

    private final long baseDelaySeconds;
    private final long maxDelaySeconds;
    private final double multiplier;
    private final int jitterPercent;
    private final Clock clock;
    private final DoubleSupplier randomFraction;

    @Autowired
    public RetryPolicy(
            @Value("${retry.base-delay-seconds:60}") long baseDelaySeconds,
            @Value("${retry.max-delay-seconds:3600}") long maxDelaySeconds,
            @Value("${retry.multiplier:2.0}") double multiplier,
            @Value("${retry.jitter-percent:100}") int jitterPercent) {
        this(baseDelaySeconds, maxDelaySeconds, multiplier, jitterPercent,
                Clock.systemUTC(), () -> ThreadLocalRandom.current().nextDouble());
    }

    /** Backward-compatible constructor: multiplier 2.0, 100% full jitter. */
    public RetryPolicy(long baseDelaySeconds, long maxDelaySeconds) {
        this(baseDelaySeconds, maxDelaySeconds, 2.0, 100);
    }

    /** Deterministic constructor for tests (clock + random fraction in [0,1)). */
    public RetryPolicy(long baseDelaySeconds, long maxDelaySeconds, double multiplier,
                       int jitterPercent, Clock clock, DoubleSupplier randomFraction) {
        this.baseDelaySeconds = Math.max(1, baseDelaySeconds);
        this.maxDelaySeconds = Math.max(1, maxDelaySeconds);
        this.multiplier = Double.isFinite(multiplier) && multiplier >= 1.0 ? multiplier : 2.0;
        this.jitterPercent = Math.max(0, Math.min(100, jitterPercent));
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.randomFraction = randomFraction == null
                ? () -> ThreadLocalRandom.current().nextDouble() : randomFraction;
    }

    /** Zero-based retry index -> capped exponential bound with the configured base. */
    public long boundSeconds(int zeroBasedRetryIndex) {
        return boundSeconds(zeroBasedRetryIndex, baseDelaySeconds);
    }

    /** Same bound with an explicit per-job base delay (falls back to configured base for invalid). */
    public long boundSeconds(int zeroBasedRetryIndex, long baseDelay) {
        int n = Math.max(0, zeroBasedRetryIndex);
        long base = Math.max(1, baseDelay);
        if (base >= maxDelaySeconds) {
            return maxDelaySeconds;
        }
        double raw = base * Math.pow(multiplier, n);
        if (!Double.isFinite(raw) || raw >= maxDelaySeconds) {
            return maxDelaySeconds;
        }
        long rounded = Math.round(raw);
        return Math.max(1, Math.min(maxDelaySeconds, rounded));
    }

    /** Full-jitter sample in [0, bound]. Never exceeds maxDelaySeconds. */
    public Duration nextDelay(int zeroBasedRetryIndex) {
        return Duration.ofSeconds(sampleSeconds(boundSeconds(zeroBasedRetryIndex)));
    }

    /** Jittered sample with an explicit per-job base delay. */
    public Duration nextDelay(int zeroBasedRetryIndex, long baseDelay) {
        return Duration.ofSeconds(sampleSeconds(boundSeconds(zeroBasedRetryIndex, baseDelay)));
    }

    public LocalDateTime nextAttemptAt(int zeroBasedRetryIndex) {
        return schedule(zeroBasedRetryIndex).nextAttemptAt();
    }

    public LocalDateTime nextAttemptAt(int zeroBasedRetryIndex, long baseDelay) {
        return schedule(zeroBasedRetryIndex, baseDelay).nextAttemptAt();
    }

    /** Consistent delay + absolute deadline from a single jitter sample. */
    public Schedule schedule(int zeroBasedRetryIndex) {
        return schedule(zeroBasedRetryIndex, baseDelaySeconds);
    }

    public Schedule schedule(int zeroBasedRetryIndex, long baseDelay) {
        long delaySeconds = sampleSeconds(boundSeconds(zeroBasedRetryIndex, baseDelay));
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime next;
        try {
            next = now.plusSeconds(delaySeconds);
        } catch (DateTimeException | ArithmeticException e) {
            log.warn("Retry deadline overflow for delay={}s; clamping to LocalDateTime.MAX", delaySeconds);
            next = LocalDateTime.MAX;
        }
        return new Schedule(delaySeconds, next);
    }

    public double getMultiplier() {
        return multiplier;
    }

    public int getJitterPercent() {
        return jitterPercent;
    }

    public long getBaseDelaySeconds() {
        return baseDelaySeconds;
    }

    public long getMaxDelaySeconds() {
        return maxDelaySeconds;
    }

    private long sampleSeconds(long bound) {
        if (bound <= 0) {
            return 0;
        }
        if (jitterPercent <= 0) {
            return bound;
        }
        long jitterBound = Math.max(0, Math.min(bound,
                Math.round(bound * (jitterPercent / 100.0))));
        long fixed = bound - jitterBound;
        if (jitterBound <= 0) {
            return bound;
        }
        double fraction = randomFraction.getAsDouble();
        if (!Double.isFinite(fraction) || fraction <= 0.0) {
            return fixed;
        }
        if (fraction >= 1.0) {
            return fixed + jitterBound;
        }
        long sampled = (long) Math.floor(fraction * (jitterBound + 1.0));
        return Math.max(0, Math.min(bound, fixed + Math.min(jitterBound, sampled)));
    }

    public record Schedule(long delaySeconds, LocalDateTime nextAttemptAt) {
    }
}
