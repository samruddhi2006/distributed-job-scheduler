package com.samruddhi.scheduler.dto;

import lombok.Builder;
import lombok.Value;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * Authenticated, sanitized monitoring snapshot for the operations dashboard.
 * Aggregate counts only — no identifiers, URLs, payloads, or tokens. The raw
 * Actuator/Prometheus surface stays admin-only and is never called by browsers.
 */
@Value
@Builder
public class MonitoringSummaryResponse {
    long jobsTotal;
    /** Jobs by status name (ACTIVE, PAUSED, ...). */
    Map<String, Long> jobsByStatus;
    /** Durable runs by status name (QUEUED, RUNNING, ...). */
    Map<String, Long> runsByStatus;
    long queuedRuns;
    /** QUEUED runs with zero attempts — public PENDING. */
    long pendingRuns;
    /** QUEUED runs with at least one failed attempt — public RETRYING. */
    long retryingRuns;
    long runningRuns;
    /** Seconds the longest-waiting QUEUED run has been due; 0 when empty. */
    long oldestDueAgeSeconds;
    long workersActive;
    long workersInactive;
    long workersDraining;
    long workersOffline;
    /** Runs currently in the dead-letter state (durable source of truth). */
    long deadLetteredRuns;
    /** Seconds since the stalest ACTIVE worker heartbeat; 0 when none. */
    long maxHeartbeatAgeSeconds;
    LocalDateTime serverTime;
    /** Milliseconds since JVM start. */
    long uptimeMillis;
    String dispatchMode;
}
