package com.samruddhi.scheduler.dto;

import lombok.Builder;
import lombok.Data;

/**
 * Result of {@code POST /jobs/{id}/cancel}: the job is paused and queued runs
 * are cancelled durably; in-flight runs get a cooperative cancel request.
 */
@Data
@Builder
public class CancelJobResponse {
    private Long jobId;
    /** Queued runs transitioned to CANCELLED immediately. */
    private int cancelledQueued;
    /** Running runs that received a cooperative cancel request. */
    private int cancelRequestedRunning;
}
