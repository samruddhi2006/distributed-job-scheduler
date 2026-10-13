package com.samruddhi.scheduler.util;

import java.util.regex.Pattern;

/**
 * Secret scrubbing for logs and audit trails. Payloads and executor output may
 * carry credentials; never log them raw. This is pattern-based defense in
 * depth — the primary control is not requesting secrets in payloads at all.
 */
public final class RedactionUtil {

    private static final Pattern SECRET_KV = Pattern.compile(
            "(?i)\\b(password|passwd|secret|api[_-]?key|access[_-]?key|auth[_-]?token|"
                    + "client[_-]?secret|private[_-]?key|bearer)\\b\\s*[:=]\\s*(\"[^\"]*\"|'[^']*'|\\S+)");
    private static final Pattern BEARER_HEADER = Pattern.compile(
            "(?i)\\bBearer\\s+[A-Za-z0-9\\-._~+/=]+");

    private RedactionUtil() {}

    /** Masks secret values and truncates to {@code maxLength} for log safety. */
    public static String mask(String input, int maxLength) {
        if (input == null) return null;
        String masked = SECRET_KV.matcher(input).replaceAll("$1=***");
        masked = BEARER_HEADER.matcher(masked).replaceAll("Bearer ***");
        return masked.length() <= maxLength ? masked : masked.substring(0, maxLength) + "...[truncated]";
    }

    public static String mask(String input) {
        return mask(input, 2000);
    }
}
