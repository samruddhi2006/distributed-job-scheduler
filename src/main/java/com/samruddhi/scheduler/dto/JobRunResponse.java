package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.FailureCategory;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.PublicStatus;
import com.samruddhi.scheduler.entity.RunStatus;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class JobRunResponse {

    private Long id;
    private Long jobId;
    /** Job display name (joined for list/detail views). */
    private String jobName;
    /** Current parent-job lifecycle status (paused/blocked queue hints). */
    private JobStatus jobStatus;
    /** Job dispatch priority (higher dispatches first only for equal due times). */
    private Integer jobPriority;
    private String occurrenceKey;
    /** Internal persisted status (kept for backward compatibility). */
    private RunStatus status;
    /** Normalized public status (PENDING/RUNNING/COMPLETED/FAILED/RETRYING/CANCELLED). */
    private PublicStatus publicStatus;
    private Integer attemptCount;
    private Integer maxAttempts;
    private LocalDateTime nextAttemptAt;
    private Long ownerWorkerId;
    /** Owner worker display name while a lease is held. */
    private String ownerWorkerName;
    /** Lease expiry (UTC) for a RUNNING run; null when no lease is held. */
    private LocalDateTime leaseExpiresAt;
    /** True only for a RUNNING run whose persisted lease has already expired. */
    private Boolean leaseExpired;
    private Long fencing;
    private Boolean cancelRequested;
    /** 1-based position in the ordered queue listing; null outside queue APIs. */
    private Long queuePosition;
    /** True when a QUEUED run is due and its parent job is ACTIVE. */
    private Boolean eligible;
    /** Why a queued run is not currently dispatchable (JOB_INACTIVE/DELAYED). */
    private String blockReason;
    /** Latest sanitized attempt error, null when none — populated on single-get and pages. */
    private String failureReason;
    /** Final failure category; populated for dead-lettered terminal runs. */
    private FailureCategory failureCategory;
    /** True when the run is dead-lettered (terminal FAILED/EXHAUSTED). */
    private Boolean deadLettered;
    private LocalDateTime deadLetteredAt;
    /** Sanitized reason the run became a dead letter. */
    private String deadLetterReason;
    /** Wall-clock span from first attempt start to last attempt end, ms; null when no attempts. */
    private Long durationMs;
    /** First attempt start (UTC); null before the first attempt. */
    private LocalDateTime startedAt;
    /** Last finished attempt end (UTC); null while no attempt has finished. */
    private LocalDateTime endedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
