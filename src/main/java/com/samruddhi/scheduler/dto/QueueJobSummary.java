package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.JobStatus;
import lombok.Builder;
import lombok.Value;

import java.time.LocalDateTime;

/** Per-job queued backlog projected for queue management. */
@Value
@Builder
public class QueueJobSummary {
    Long jobId;
    String jobName;
    JobStatus jobStatus;
    Integer priority;
    long queuedRuns;
    /** QUEUED runs with zero attempts (never started). */
    long pendingRuns;
    /** QUEUED runs that already have at least one failed attempt. */
    long retryingRuns;
    /** Oldest queued deadline; null when every queued row is orphaned. */
    LocalDateTime oldestDueAt;
    /** Seconds the oldest due deadline is overdue; 0 when not yet due or blocked. */
    long oldestDueAgeSeconds;
    /** True when the job is ACTIVE and its oldest run is due now. */
    boolean eligible;
}
