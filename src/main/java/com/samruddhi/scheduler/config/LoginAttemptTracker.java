package com.samruddhi.scheduler.config;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Progressive login-throttle state (WS2 rate limiting). Pure logic, no I/O,
 * fully unit-tested; the servlet filter is a thin adapter around it.
 *
 * <p>Policy per client key (first X-Forwarded-For entry, else remote address):
 * failures are counted in a rolling 5-minute window. A handful of typos cost
 * nothing; sustained guessing is first delayed, then rejected with 429:
 *
 * <ul>
 *   <li>&lt; 10 failures → no penalty (typo tolerance)</li>
 *   <li>10–29 → up to 500 ms pre-auth delay</li>
 *   <li>30–99 → up to 2 s pre-auth delay</li>
 *   <li>&ge; 100 → reject (429 + Retry-After) until the window drains</li>
 * </ul>
 *
 * <p>A success resets the key. Loopback clients are never rejected (local ops
 * stay reachable) but still see at most a 1 s delay. Delays are capped so a
 * throttle can never wedge the container thread pool; rejection (429) holds
 * no thread at all.
 */
public class LoginAttemptTracker {

    static final Duration WINDOW = Duration.ofMinutes(5);
    static final int DELAY_FROM = 10;
    static final int HEAVY_DELAY_FROM = 30;
    static final int REJECT_FROM = 100;
    static final long MAX_DELAY_MS = 2000;
    static final long LOOPBACK_MAX_DELAY_MS = 1000;

    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");

    private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();

    /** Pre-auth decision for a request arriving now. */
    public Decision evaluate(String key, Instant now) {
        int fails = prune(key, now);
        if (fails < DELAY_FROM) return Decision.allow(0);
        if (isLoopback(key)) return Decision.allow(Math.min(LOOPBACK_MAX_DELAY_MS, delayFor(fails)));
        if (fails >= REJECT_FROM) return Decision.reject();
        return Decision.allow(Math.min(MAX_DELAY_MS, delayFor(fails)));
    }

    public void recordFailure(String key, Instant now) {
        failures.computeIfAbsent(normalize(key), k -> new ArrayDeque<>()).addLast(now);
        prune(key, now);
    }

    public void recordSuccess(String key) {
        failures.remove(normalize(key));
    }

    /** For tests/clients: how many failures are currently banked. */
    int failureCount(String key, Instant now) {
        return prune(key, now);
    }

    private int prune(String key, Instant now) {
        Deque<Instant> queue = failures.get(normalize(key));
        if (queue == null) return 0;
        Instant cutoff = now.minus(WINDOW);
        while (!queue.isEmpty() && queue.peekFirst().isBefore(cutoff)) queue.pollFirst();
        if (queue.isEmpty()) {
            failures.remove(normalize(key));
            return 0;
        }
        return queue.size();
    }

    private static long delayFor(int fails) {
        if (fails < HEAVY_DELAY_FROM) return 500;
        return 2000;
    }

    static boolean isLoopback(String key) {
        return LOOPBACK.contains(normalize(key));
    }

    private static String normalize(String key) {
        return key == null ? "unknown" : key.strip().toLowerCase();
    }

    public record Decision(boolean allowed, long delayMs) {
        static Decision allow(long delayMs) {
            return new Decision(true, Math.max(0, delayMs));
        }

        static Decision reject() {
            return new Decision(false, 0);
        }
    }
}
