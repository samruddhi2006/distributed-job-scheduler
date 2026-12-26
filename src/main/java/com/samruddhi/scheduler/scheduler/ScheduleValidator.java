package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.entity.IntervalUnit;
import org.springframework.scheduling.support.CronExpression;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Set;

/**
 * Shared validation/normalization for schedule configuration. Backend
 * validation is authoritative: API requests must fail cleanly (400) before a
 * row ever hits the V13/V14 CHECK constraints.
 */
public final class ScheduleValidator {

    public static final String RUN_ONCE = "RUN_ONCE";
    public static final String LATEST_ONLY = "LATEST_ONLY";
    public static final Set<String> SUPPORTED_MISFIRE_POLICIES = Set.of("SKIP", LATEST_ONLY, "CATCH_UP");

    /** Upper bound on a single interval step: 10 years. */
    public static final long MAX_INTERVAL_SECONDS = 10L * 365L * 86400L;

    private ScheduleValidator() {}

    /**
     * Normalizes a misfire policy. {@code RUN_ONCE} is accepted as the clearer
     * alias for the single-catch-up policy {@code LATEST_ONLY} and persisted as
     * {@code LATEST_ONLY} (backwards compatible with existing DB rows).
     *
     * @return normalized policy or {@code null} when input is null/blank
     */
    public static String normalizeMisfirePolicy(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String value = raw.strip().toUpperCase();
        if (RUN_ONCE.equals(value)) return LATEST_ONLY;
        if (!SUPPORTED_MISFIRE_POLICIES.contains(value)) {
            throw new IllegalArgumentException("Unsupported misfirePolicy '" + raw
                    + "' (supported: SKIP, LATEST_ONLY, RUN_ONCE, CATCH_UP)");
        }
        return value;
    }

    public static void validateCron(String expression) {
        if (expression == null || expression.isBlank()) {
            throw new IllegalArgumentException("scheduleExpression is required for CRON jobs");
        }
        if (!CronExpression.isValidExpression(expression.strip())) {
            throw new IllegalArgumentException("Invalid cron scheduleExpression: " + expression);
        }
    }

    public static void validateInterval(Integer value, IntervalUnit unit) {
        if (value == null || unit == null) {
            throw new IllegalArgumentException(
                    "intervalValue and intervalUnit are required for INTERVAL jobs");
        }
        if (value <= 0) {
            throw new IllegalArgumentException("intervalValue must be >= 1");
        }
        long seconds;
        try {
            seconds = Math.multiplyExact(value.longValue(), unit.toSeconds());
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("intervalValue is too large");
        }
        if (seconds > MAX_INTERVAL_SECONDS) {
            throw new IllegalArgumentException("Interval must not exceed 10 years");
        }
    }

    public static long intervalSeconds(Integer value, IntervalUnit unit) {
        validateInterval(value, unit);
        return Math.multiplyExact(value.longValue(), unit.toSeconds());
    }

    public static void validateTimezone(String timezone) {
        if (timezone == null || timezone.isBlank()) return;
        try {
            ZoneId.of(timezone.strip());
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("Invalid timezone: " + timezone);
        }
    }
}
