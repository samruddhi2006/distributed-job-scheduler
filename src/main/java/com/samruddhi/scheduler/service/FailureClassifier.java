package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.FailureCategory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/**
 * Deterministic, side-effect-free failure classification and error-message
 * hygiene. Classification is message/exception based so it works for both the
 * scheduler ack path and lease reconciliation without a second registry.
 *
 * <p>Retryable categories default to transient/infrastructure/worker execution
 * failures plus UNKNOWN (preserving the historical retry-on-any-error
 * behavior). Permanent, configuration, validation and cancellation categories
 * are never retried automatically. Error text is sanitized and truncated for
 * persistence/display: stack frames are dropped and token/password/secret
 * patterns are redacted.
 */
@Component
public class FailureClassifier {

    public static final String DEFAULT_RETRYABLE_CATEGORIES =
            "TRANSIENT,TIMEOUT,WORKER_UNAVAILABLE,LEASE_EXPIRED,EXECUTION_ERROR,UNKNOWN";
    public static final int DEFAULT_MAX_ERROR_LENGTH = 512;

    private static final Pattern ANSI_ESCAPE = Pattern.compile("\\u001B\\[[;\\d]*[ -/]*[@-~]");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}&&[^\\t\\n\\r]]");
    private static final Pattern INLINE_FRAME =
            Pattern.compile("\\s+at\\s+[\\w.$]+\\([^)]*\\)");
    private static final Pattern STACK_LINE =
            Pattern.compile("^\\s*(?:at\\s+|Caused by:|Suppressed:|\\.\\.\\.\\s+\\d+\\s+more)");
    private static final Pattern BEARER =
            Pattern.compile("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]+");
    private static final Pattern JSON_SECRET = Pattern.compile(
            "(?i)(\"(?:password|passwd|pwd|secret|token|api[_-]?key|authorization|lease[_-]?token)\"\\s*:\\s*\")[^\"]*(\")");
    private static final Pattern KEY_VALUE_SECRET = Pattern.compile(
            "(?i)((?:password|passwd|pwd|secret|token|api[_-]?key|authorization|lease[_-]?token|x-worker-token)\\s*[=:]\\s*)([^\\s,;}\"']+)");
    private static final Pattern URL_USERINFO =
            Pattern.compile("(?i)(://[^/\\s:@]+:)[^@\\s]+@");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private final Set<FailureCategory> retryableCategories;
    private final int maxErrorLength;

    @Autowired
    public FailureClassifier(
            @Value("${retry.retryable-categories:" + DEFAULT_RETRYABLE_CATEGORIES + "}")
            String retryableCategories,
            @Value("${retry.max-error-length:" + DEFAULT_MAX_ERROR_LENGTH + "}")
            int maxErrorLength) {
        this.retryableCategories = Collections.unmodifiableSet(parseCategories(retryableCategories));
        this.maxErrorLength = Math.max(8, maxErrorLength);
    }

    public FailureClassifier() {
        this(DEFAULT_RETRYABLE_CATEGORIES, DEFAULT_MAX_ERROR_LENGTH);
    }

    public FailureClassification classify(String error) {
        String safe = sanitizeError(error);
        if (safe == null) {
            safe = "Unknown failure";
        }
        FailureCategory category = classifyCategory(error == null ? "" : error.toLowerCase(Locale.ROOT));
        return new FailureClassification(category, isRetryable(category), category.name(), safe);
    }

    public FailureClassification classify(Throwable throwable) {
        if (throwable == null) {
            return classify((String) null);
        }
        String detail = throwable.getMessage();
        FailureCategory category = classifyCategory(
                (throwable.getClass().getName() + ": " + (detail == null ? "" : detail))
                        .toLowerCase(Locale.ROOT));
        if (throwable instanceof SocketTimeoutException || throwable instanceof TimeoutException) {
            category = FailureCategory.TIMEOUT;
        } else if (throwable instanceof ConnectException
                || throwable instanceof UnknownHostException
                || throwable instanceof NoRouteToHostException) {
            category = FailureCategory.WORKER_UNAVAILABLE;
        } else if (throwable instanceof IllegalArgumentException
                && category == FailureCategory.UNKNOWN) {
            category = FailureCategory.VALIDATION_ERROR;
        }
        String safe = sanitizeError(detail == null || detail.isBlank()
                ? throwable.getClass().getSimpleName() : detail);
        if (safe == null) {
            safe = throwable.getClass().getSimpleName();
        }
        return new FailureClassification(category, isRetryable(category), category.name(), safe);
    }

    public boolean isRetryable(FailureCategory category) {
        return category != null && retryableCategories.contains(category);
    }

    public Set<FailureCategory> getRetryableCategories() {
        return retryableCategories;
    }

    public int getMaxErrorLength() {
        return maxErrorLength;
    }

    /**
     * Sanitizes error text for safe persistence/display: strips ANSI escapes,
     * drops stack-trace lines/inline frames, redacts common secret shapes,
     * collapses whitespace and truncates to the configured bound.
     *
     * @return null for null/blank input
     */
    public String sanitizeError(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = ANSI_ESCAPE.matcher(raw).replaceAll("");
        cleaned = cleaned.replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder kept = new StringBuilder();
        for (String line : cleaned.split("\n")) {
            if (STACK_LINE.matcher(line).find()) {
                continue;
            }
            String stripped = line.strip();
            if (stripped.isEmpty()) {
                continue;
            }
            if (kept.length() > 0) {
                kept.append(' ');
            }
            kept.append(stripped);
        }
        if (kept.length() == 0) {
            return null;
        }
        String result = INLINE_FRAME.matcher(kept.toString()).replaceAll(" ");
        result = CONTROL.matcher(result).replaceAll("");
        result = BEARER.matcher(result).replaceAll("$1[REDACTED]");
        result = JSON_SECRET.matcher(result).replaceAll("$1[REDACTED]$2");
        result = KEY_VALUE_SECRET.matcher(result).replaceAll("$1[REDACTED]");
        result = URL_USERINFO.matcher(result).replaceAll("$1[REDACTED]@");
        result = WHITESPACE.matcher(result).replaceAll(" ").strip();
        if (result.isEmpty()) {
            return null;
        }
        return truncate(result, maxErrorLength);
    }

    public String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        if (maxLength <= 3) {
            return value.substring(0, Math.max(0, maxLength));
        }
        return value.substring(0, maxLength - 3) + "...";
    }

    private static Set<FailureCategory> parseCategories(String raw) {
        EnumSet<FailureCategory> parsed = EnumSet.noneOf(FailureCategory.class);
        String source = raw == null ? DEFAULT_RETRYABLE_CATEGORIES : raw;
        if (source.isBlank()) {
            return parsed;
        }
        for (String part : source.split(",")) {
            String token = part.strip();
            if (token.isEmpty()) {
                continue;
            }
            try {
                parsed.add(FailureCategory.valueOf(token.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        "Unknown failure category in retry.retryable-categories: " + token, e);
            }
        }
        return parsed;
    }

    private static FailureCategory classifyCategory(String lower) {
        if (lower == null || lower.isBlank()) {
            return FailureCategory.UNKNOWN;
        }
        if (containsAny(lower, "cancel", "cancelled", "canceled")) {
            return FailureCategory.CANCELLED;
        }
        if ((lower.contains("lease") && containsAny(lower, "expired", "superseded", "stale", "orphan"))
                || containsAny(lower, "lease expired", "lease superseded", "stale lease",
                "lease lost", "no longer owns the lease")) {
            return FailureCategory.LEASE_EXPIRED;
        }
        if (containsAny(lower, "timeout", "timed out", "time out", "deadline exceeded",
                "time limit", "gateway timeout") || hasStatus(lower, 408) || hasStatus(lower, 504)) {
            return FailureCategory.TIMEOUT;
        }
        if (containsAny(lower, "no worker", "no healthy worker", "worker unavailable",
                "worker offline", "worker unreachable", "worker communication",
                "connection refused", "unknown host", "no route to host",
                "econnrefused", "connectexception")) {
            return FailureCategory.WORKER_UNAVAILABLE;
        }
        if (containsAny(lower, "validation", "invalid payload", "invalid input",
                "invalid request", "bad request", "malformed", "json parse",
                "deserializ", "payload version mismatch", "schema")
                || hasStatus(lower, 400) || hasStatus(lower, 422)) {
            return FailureCategory.VALIDATION_ERROR;
        }
        if (containsAny(lower, "configuration", "misconfigur", "not configured",
                "missing config", "unknown job type", "unsupported job type",
                "no executor", "executor not found", "class not found",
                "unsupported job", "unknown schedule")) {
            return FailureCategory.CONFIGURATION_ERROR;
        }
        if (containsAny(lower, "permanent", "unauthorized", "forbidden", "not found",
                "conflict", "unprocessable", "not active", "disabled",
                "unsupported operation", "illegal argument")
                || hasStatus(lower, 401) || hasStatus(lower, 403)
                || hasStatus(lower, 404) || hasStatus(lower, 409)) {
            return FailureCategory.PERMANENT;
        }
        if (containsAny(lower, "transient", "temporary", "temporarily", "unavailable",
                "rate limit", "too many requests", "connection reset", "broken pipe",
                "network", "socket", "i/o", "ioexception", "econnreset",
                "service unavailable", "bad gateway", "internal server error")
                || hasStatus(lower, 429) || hasStatus(lower, 500)
                || hasStatus(lower, 502) || hasStatus(lower, 503)) {
            return FailureCategory.TRANSIENT;
        }
        if (containsAny(lower, "execution failed", "job failed", "script failed",
                "exit code", "command failed", "process failed", "database error",
                "query failed", "sql", "runtime exception", "executor threw",
                "task failed")) {
            return FailureCategory.EXECUTION_ERROR;
        }
        return FailureCategory.UNKNOWN;
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasStatus(String lower, int code) {
        return Pattern.compile(".*(?:http|status|code)[^0-9]{0,12}" + code + "\\b.*")
                .matcher(lower)
                .matches();
    }
}
