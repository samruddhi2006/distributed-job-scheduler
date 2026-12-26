package com.samruddhi.scheduler.dto;

import lombok.Builder;
import lombok.Value;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Bounded failure overview derived from durable attempt and run diagnostics.
 * No payloads, error bodies or secrets are included.
 */
@Value
@Builder
public class FailureSummaryResponse {
    long totalAttemptFailures;
    long retriesScheduled;
    long noRetryFailures;
    long exhaustedFailures;
    long leaseExpiredAttempts;
    long deadLetteredRuns;
    long failedRuns;
    long exhaustedRuns;
    long retryingRuns;
    List<FailureCategoryCount> failuresByCategory;
    List<FailureCategoryCount> deadLettersByCategory;
    LocalDateTime generatedAt;
}
