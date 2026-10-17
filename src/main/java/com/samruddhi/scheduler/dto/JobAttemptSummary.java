package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.AttemptStatus;
import lombok.Builder;
import lombok.Value;

import java.time.LocalDateTime;

/**
 * Lean global attempt row. Deliberately excludes {@code leaseToken} (internal
 * fencing secret), {@code output} and {@code error} bodies (potentially
 * sensitive, 64KB each) — the per-run detail endpoint serves those to admins.
 */
@Value
@Builder
public class JobAttemptSummary {
    Long id;
    Long runId;
    Long jobId;
    Integer attemptNumber;
    Long workerId;
    AttemptStatus status;
    LocalDateTime startedAt;
    LocalDateTime endedAt;
    Long durationMs;
}
