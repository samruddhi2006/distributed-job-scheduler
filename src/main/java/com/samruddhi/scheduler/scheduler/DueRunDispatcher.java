package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.client.WorkerClient;
import com.samruddhi.scheduler.dto.WorkerJobExecutionRequest;
import com.samruddhi.scheduler.dto.WorkerJobExecutionResponse;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.exception.WorkerCommunicationException;
import com.samruddhi.scheduler.metrics.SchedulerMetrics;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.service.JobRunService;
import com.samruddhi.scheduler.service.LeaseClaimService;
import com.samruddhi.scheduler.service.WorkerSelectionService;
import com.samruddhi.scheduler.service.WorkerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Optional;

/**
 * Durable-path dispatcher (corrections 1, 2, 6). Strict sequence per run:
 *
 * <ol>
 *   <li>Fetch the run with its job.</li>
 *   <li>Enforce overlap policy (serializes non-overlapping jobs at dispatch).</li>
 *   <li>Select a healthy worker. None available → leave QUEUED, return.</li>
 *   <li>Atomically claim (worker + token + fencing + reserved attempt).</li>
 *   <li>Dispatch with the exact claim context.</li>
 *   <li>Ack only if the claim is still valid (fenced record).</li>
 * </ol>
 *
 * <p>Send-failure taxonomy: causes proving the bytes never left
 * ({@link ConnectException}, {@link UnknownHostException},
 * {@link NoRouteToHostException}) release the reserved slot. Everything else
 * (timeouts, 5xx, empty responses) is AMBIGUOUS — the run stays RUNNING for
 * the reconciler, which records a TIMED_OUT attempt for the reserved slot.
 */
@Component
@Profile("scheduler")
public class DueRunDispatcher {

    private static final Logger log = LoggerFactory.getLogger(DueRunDispatcher.class);

    private final JobRunRepository runRepository;
    private final JobRunService jobRunService;
    private final LeaseClaimService claimService;
    private final WorkerSelectionService selectionService;
    private final WorkerService workerService;
    private final WorkerClient workerClient;
    private final SchedulerMetrics metrics;

    public DueRunDispatcher(JobRunRepository runRepository, JobRunService jobRunService,
                            LeaseClaimService claimService, WorkerSelectionService selectionService,
                            WorkerService workerService, WorkerClient workerClient,
                            SchedulerMetrics metrics) {
        this.runRepository = runRepository;
        this.jobRunService = jobRunService;
        this.claimService = claimService;
        this.selectionService = selectionService;
        this.workerService = workerService;
        this.workerClient = workerClient;
        this.metrics = metrics;
    }

    /** Dispatches one run; returns true when a terminal ack was recorded. */
    public boolean dispatchDueRun(Long runId) {
        Optional<JobRun> opt = runRepository.findRunWithJob(runId);
        if (opt.isEmpty()) return false;
        Job job = opt.get().getJob();

        // Overlap policy enforced against OTHER runs: without this, two QUEUED
        // manual triggers for allowOverlap=false jobs would dispatch concurrently.
        if (Boolean.FALSE.equals(job.getAllowOverlap())
                && (runRepository.existsByJobIdAndStatusIn(job.getId(), List.of(RunStatus.RUNNING))
                    || runRepository.existsByJobIdAndStatusInAndIdNot(job.getId(),
                            List.of(RunStatus.QUEUED, RunStatus.RUNNING), runId))) {
            log.debug("Run {} deferred (job {} has another active run, overlap=false)", runId, job.getId());
            return false;
        }

        Worker worker;
        try {
            var selected = selectionService.selectWorker();
            worker = workerService.getWorkerEntityById(selected.getId());
        } catch (IllegalStateException e) {
            log.warn("No worker for run {}, leaving QUEUED", runId);
            return false;
        }

        Optional<LeaseClaimService.Claim> claim = claimService.claimDueRun(runId, worker);
        if (claim.isEmpty()) {
            log.debug("Lost claim race for run {}", runId);
            return false;
        }
        var c = claim.get();
        String idempotencyKey = "job-" + job.getId() + "-run-" + runId + "-attempt-" + c.attemptNumber();
        WorkerJobExecutionRequest request = WorkerJobExecutionRequest.builder()
                .jobId(job.getId())
                .runId(runId)
                .attemptNumber(c.attemptNumber())
                .leaseToken(c.leaseToken())
                .fencing(c.fencing())
                .payloadVersion(job.getPayloadVersion())
                .runPayload(opt.get().getRunPayload())
                .idempotencyKey(idempotencyKey)
                .traceId(idempotencyKey)
                .build();

        WorkerJobExecutionResponse response;
        try {
            response = workerClient.executeJob(worker, request);
        } catch (WorkerCommunicationException e) {
            if (isProvenUnsent(e)) {
                log.warn("Run {} provably unsent ({}), releasing slot", runId, rootCause(e));
                metrics.sendFailureUnsent();
                claimService.releaseUnsentClaim(runId, c.leaseToken());
            } else {
                log.warn("Run {} dispatch ambiguous ({}), leaving RUNNING for reconciler", runId, rootCause(e));
                metrics.sendFailureAmbiguous();
            }
            return false;
        } catch (Exception e) {
            log.warn("Run {} dispatch ambiguous ({}), leaving RUNNING for reconciler", runId, e.toString());
            metrics.sendFailureAmbiguous();
            return false;
        }

        boolean success = response != null && response.isSuccess();
        jobRunService.recordAttemptResult(runId, worker, c.leaseToken(), c.fencing(), c.attemptNumber(),
                success, response == null ? null : response.getOutput(),
                success ? null : (response == null ? "empty response" : response.getMessage()));
        return true;
    }

    /** Only transport failures that prove the request never left count as unsent. */
    static boolean isProvenUnsent(WorkerCommunicationException e) {
        Throwable t = e.getCause();
        while (t != null) {
            if (t instanceof ConnectException || t instanceof UnknownHostException
                    || t instanceof NoRouteToHostException) return true;
            if (t.getCause() == t) break;
            t = t.getCause();
        }
        return false;
    }

    private static String rootCause(Exception e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) t = t.getCause();
        return t.toString();
    }
}
