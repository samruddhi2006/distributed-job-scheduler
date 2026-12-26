package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.FailureCategory;

/**
 * Classifier output for one failure. The message is already sanitized and
 * truncated for safe persistence/display.
 */
public record FailureClassification(
        FailureCategory category,
        boolean retryable,
        String errorCode,
        String sanitizedMessage) {
}
