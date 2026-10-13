package com.samruddhi.scheduler.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkerJobExecutionRequest {

    private Long jobId;

    /** Legacy execution id (job_execution); null on the durable path. */
    private Long executionId;

    // --- Durable run context (null on legacy dispatches) ---
    private Long runId;
    private Integer attemptNumber;
    private UUID leaseToken;
    private Long fencing;
    private Integer payloadVersion;
    /** Per-run payload override (manual triggers); worker prefers it over job payload. */
    private String runPayload;
    /** Downstream idempotency key: job-&lt;id&gt;-run-&lt;id&gt;-attempt-&lt;n&gt;. */
    private String idempotencyKey;
    private String traceId;
}