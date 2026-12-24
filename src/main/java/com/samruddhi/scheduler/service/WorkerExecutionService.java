package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.WorkerJobExecutionRequest;
import com.samruddhi.scheduler.dto.WorkerJobExecutionResponse;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.repository.JobAttemptRepository;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.worker.ExecutionContext;
import com.samruddhi.scheduler.worker.JobExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("worker")
public class WorkerExecutionService {

    private static final Logger log =
            LoggerFactory.getLogger(WorkerExecutionService.class);

    private final JobRepository jobRepository;

    private final JobExecutorFactory jobExecutorFactory;

    private final JobRunRepository jobRunRepository;

    private final JobAttemptRepository jobAttemptRepository;

    private final LeaseRenewer leaseRenewer;

    public WorkerExecutionService(
            JobRepository jobRepository,
            JobExecutorFactory jobExecutorFactory,
            JobRunRepository jobRunRepository,
            JobAttemptRepository jobAttemptRepository,
            LeaseRenewer leaseRenewer
    ) {
        this.jobRepository = jobRepository;
        this.jobExecutorFactory = jobExecutorFactory;
        this.jobRunRepository = jobRunRepository;
        this.jobAttemptRepository = jobAttemptRepository;
        this.leaseRenewer = leaseRenewer;
    }

    // Deliberately NOT transactional (Phase 6 §10.1): the executor performs
    // network/process/DB work that can run for minutes. Holding a DB
    // transaction (and pooled connection) around it starves the pool and
    // escalates lock contention. All reads below run in their own short
    // transactions; lease renewal uses its own session.
    public WorkerJobExecutionResponse execute(
            WorkerJobExecutionRequest request
    ) {

        if (request.getTraceId() != null) MDC.put("traceId", request.getTraceId());
        try {
            return doExecute(request);
        } finally {
            MDC.remove("traceId");
        }
    }

    private WorkerJobExecutionResponse doExecute(
            WorkerJobExecutionRequest request
    ) {

        log.info(
                "Worker received execution request. jobId={}, executionId={}",
                request.getJobId(),
                request.getExecutionId()
        );

        try {

            Job job =
                    jobRepository.findById(
                            request.getJobId()
                    ).orElseThrow(() ->
                            new ResourceNotFoundException(
                                    "Job not found with id "
                                            + request.getJobId()
                            )
                    );

            log.info(
                    "Executing job {} of type {}",
                    job.getName(),
                    job.getType()
            );

            if (job.getStatus() != JobStatus.ACTIVE) {
                return WorkerJobExecutionResponse.builder()
                        .success(false)
                        .message("Job is not ACTIVE (status=" + job.getStatus() + ")")
                        .executionId(request.getExecutionId())
                        .build();
            }

            // Durable-path lease pre-check (correction 5). This validates ownership
            // at dispatch-receipt time only: it CANNOT guarantee the lease survives
            // the external call itself. True protection for API side effects comes
            // from the propagated idempotency key; for anything else, the
            // reconciler + append-only attempt history is the safety net.
            if (request.getRunId() != null) {
                WorkerJobExecutionResponse rejection = checkRunLease(request, job);
                if (rejection != null) return rejection;
            }

            JobExecutor executor =
                    jobExecutorFactory.getExecutor(
                            job.getType()
                    );

            log.info(
                    "Selected executor {} for job {}",
                    executor.getClass().getSimpleName(),
                    job.getName()
            );

            ExecutionContext context = new ExecutionContext(
                    request.getRunId(), request.getAttemptNumber(),
                    request.getIdempotencyKey(), request.getTraceId());
            // Per-run payload override (manual triggers): applied to a transient,
            // never-persisted copy so the job's configured payload is untouched.
            // The payload-version check is skipped for explicit overrides.
            Job effectiveJob = job;
            if (request.getRunPayload() != null) {
                effectiveJob = copyWithPayload(job, request.getRunPayload());
            }
            String output;
            if (request.getRunId() != null && request.getLeaseToken() != null) {
                // Durable path: renew the lease while the executor runs so long
                // executions are not reclaimed mid-flight. If ownership was lost,
                // report failure — the scheduler's fencing check rejects the ack.
                try (LeaseRenewer.RenewalSession renewal =
                             leaseRenewer.start(request.getRunId(), request.getLeaseToken())) {
                    output = executor.execute(effectiveJob, context);
                    if (renewal.isSuperseded()) {
                        return failureResponse(request,
                                "Lease superseded during execution of run " + request.getRunId());
                    }
                }
            } else {
                output = executor.execute(effectiveJob, context);
            }

            log.info(
                    "Job {} executed successfully",
                    job.getName()
            );

            return WorkerJobExecutionResponse.builder()
                    .success(true)
                    .message("Job executed successfully")
                    .output(output != null && output.length() > 65536
                            ? output.substring(0, 65536) + "...[truncated]" : output)
                    .executionId(request.getExecutionId())
                    .build();

        } catch (Exception exception) {

            log.error(
                    "Job execution failed. jobId={}, executionId={}",
                    request.getJobId(),
                    request.getExecutionId(),
                    exception
            );

            return WorkerJobExecutionResponse.builder()
                    .success(false)
                    .message(
                            exception.getMessage() != null
                                    ? exception.getMessage()
                                    : "Job execution failed"
                    )
                    .executionId(request.getExecutionId())
                    .build();
        }
    }

    /**
     * Returns a rejection response when the run lease is invalid, stale, already
     * consumed for this attempt, or bound to a different payload version.
     * Null means the worker may proceed.
     */
    private WorkerJobExecutionResponse checkRunLease(WorkerJobExecutionRequest request, Job job) {
        JobRun run = jobRunRepository.findById(request.getRunId()).orElse(null);
        if (run == null) {
            return stale(request, "unknown run " + request.getRunId());
        }
        if (run.getStatus() != RunStatus.RUNNING
                || !java.util.Objects.equals(request.getLeaseToken(), run.getLeaseToken())
                || !java.util.Objects.equals(request.getFencing(), run.getFencing())) {
            return stale(request, "stale lease for run " + request.getRunId()
                    + " (superseded or expired before execution started)");
        }
        if (Boolean.TRUE.equals(run.getCancelRequested()) || run.getStatus() == RunStatus.CANCELLED) {
            return stale(request, "run " + request.getRunId() + " was cancelled");
        }
        if (jobAttemptRepository.findByRunIdAndAttemptNumber(
                request.getRunId(), request.getAttemptNumber()).isPresent()) {
            return stale(request, "duplicate delivery for run " + request.getRunId()
                    + " attempt " + request.getAttemptNumber());
        }
        if (request.getPayloadVersion() != null && request.getRunPayload() == null
                && !request.getPayloadVersion().equals(job.getPayloadVersion())) {
            return stale(request, "payload version mismatch for run " + request.getRunId()
                    + " (job config changed mid-flight)");
        }
        return null;
    }

    private WorkerJobExecutionResponse stale(WorkerJobExecutionRequest request, String reason) {
        log.warn("Rejecting execution: {}", reason);
        return failureResponse(request, reason);
    }

    private WorkerJobExecutionResponse failureResponse(WorkerJobExecutionRequest request, String reason) {
        return WorkerJobExecutionResponse.builder()
                .success(false)
                .message(reason)
                .executionId(request.getExecutionId())
                .build();
    }

    /** Transient override copy: never attached to the persistence context. */
    private Job copyWithPayload(Job job, String payload) {
        return Job.builder()
                .id(job.getId())
                .name(job.getName())
                .description(job.getDescription())
                .type(job.getType())
                .scheduleExpression(job.getScheduleExpression())
                .maxRetries(job.getMaxRetries())
                .retryDelaySeconds(job.getRetryDelaySeconds())
                .status(job.getStatus())
                .timezone(job.getTimezone())
                .allowOverlap(job.getAllowOverlap())
                .payload(payload)
                .payloadVersion(job.getPayloadVersion())
                .timeoutSeconds(job.getTimeoutSeconds())
                .priority(job.getPriority())
                .build();
    }
}
