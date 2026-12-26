package com.samruddhi.scheduler.dto;

import lombok.Builder;
import lombok.Value;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Queue visibility snapshot. Counts are derived from existing durable run and
 * worker rows; no extra state or migration is required.
 */
@Value
@Builder
public class QueueSummaryResponse {
    LocalDateTime generatedAt;
    long queuedRuns;
    /** QUEUED runs with zero attempts (public PENDING). */
    long pendingRuns;
    /** QUEUED runs with at least one attempt (public RETRYING). */
    long retryingRuns;
    /** QUEUED rows that are due now and owned by an ACTIVE job. */
    long dueRuns;
    /** QUEUED rows owned by an ACTIVE job whose deadline is still in the future. */
    long delayedRuns;
    /** QUEUED rows whose parent job is not ACTIVE (parked, never dispatched). */
    long blockedRuns;
    long runningRuns;
    /** Seconds the oldest runnable due row has waited; 0 when none is due. */
    long oldestDueAgeSeconds;
    long workersActive;
    long workersInactive;
    long workersDraining;
    long workersOffline;
    int dispatchInFlight;
    int dispatchQueued;
    /** Per-job backlog ordered by oldest due deadline, then priority. */
    List<QueueJobSummary> jobs;
}
