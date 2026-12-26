package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.metrics.SchedulerMetrics;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.service.JobDispatchService;
import com.samruddhi.scheduler.service.JobRunService;
import com.samruddhi.scheduler.service.WorkerSelectionService;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Persistent-retry poller (Phase 2). Picks up JobRuns whose nextAttemptAt is due
 * and re-dispatches them. Survives restarts because nextAttemptAt is durable.
 * Full fencing-lease claiming lands in Phase 4; this poller uses the same
 * select+dispatch path as the main scheduler for now.
 */
@Component
@Profile("scheduler")
public class RetryPoller {

    private static final Logger log = LoggerFactory.getLogger(RetryPoller.class);

    private final JobRunService jobRunService;
    private final WorkerSelectionService workerSelectionService;
    private final JobDispatchService jobDispatchService;
    private final DueRunDispatcher dueRunDispatcher;
    private final JobRunRepository runRepository;
    private final SchedulerMetrics metrics;
    private final DispatchWorkPool dispatchPool;
    private final String dispatchMode;
    private final int batchSize;

    public RetryPoller(JobRunService jobRunService,
                       WorkerSelectionService workerSelectionService,
                       JobDispatchService jobDispatchService,
                       DueRunDispatcher dueRunDispatcher,
                       JobRunRepository runRepository,
                       SchedulerMetrics metrics,
                       @Value("${dispatch.mode:legacy}") String dispatchMode,
                       @Value("${scheduler.retry-batch-size:50}") int batchSize) {
        this(jobRunService, workerSelectionService, jobDispatchService, dueRunDispatcher,
                runRepository, metrics, dispatchMode, batchSize, null);
    }

    @Autowired
    public RetryPoller(JobRunService jobRunService,
                       WorkerSelectionService workerSelectionService,
                       JobDispatchService jobDispatchService,
                       DueRunDispatcher dueRunDispatcher,
                       JobRunRepository runRepository,
                       SchedulerMetrics metrics,
                       @Value("${dispatch.mode:legacy}") String dispatchMode,
                       @Value("${scheduler.retry-batch-size:50}") int batchSize,
                       DispatchWorkPool dispatchPool) {
        this.jobRunService = jobRunService;
        this.workerSelectionService = workerSelectionService;
        this.jobDispatchService = jobDispatchService;
        this.dueRunDispatcher = dueRunDispatcher;
        this.runRepository = runRepository;
        this.metrics = metrics;
        this.dispatchMode = dispatchMode == null ? "legacy" : dispatchMode.toLowerCase();
        this.batchSize = batchSize;
        this.dispatchPool = dispatchPool;
    }

    @Scheduled(fixedDelayString = "${scheduler.retry-poller-ms:15000}")
    @SchedulerLock(name = "retryPoll", lockAtMostFor = "50s", lockAtLeastFor = "2s")
    public void poll() {
        try {
            List<JobRun> due = new java.util.ArrayList<>(jobRunService.dueRetries(LocalDateTime.now(), batchSize));
            // Durable mode owns every QUEUED run. A QUEUED row with no deadline
            // is a pre-cutover artifact (legacy dispatch cleared nextAttemptAt);
            // recover it here so it is not stuck forever in the Runs list.
            if ("durable".equals(dispatchMode)) {
                for (JobRun orphan : jobRunService.orphanedQueued(batchSize)) {
                    if (!due.contains(orphan)) due.add(orphan);
                }
            }
            if (due.isEmpty()) {
                log.debug("Retry poll: nothing due");
                return;
            }
            log.info("Retry poll: {} run(s) due", due.size());
            for (JobRun run : due) {
                if ("durable".equals(dispatchMode)) {
                    // Durable gate: claim → dispatch with claim context → fenced ack.
                    // Production uses the bounded pool; claiming happens inside the
                    // task so an executor-queued run never holds a lease.
                    if (dispatchPool == null) {
                        dispatchDurably(run.getId());
                    } else {
                        dispatchPool.trySubmit(run.getId(), () -> dispatchDurably(run.getId()));
                    }
                    continue;
                }
                if ("shadow".equals(dispatchMode)) {
                    log.info("Shadow compare: retry-due run {}/{} would dispatch via durable path",
                            run.getId(), run.getOccurrenceKey());
                }
                try {
                    WorkerResponse worker = workerSelectionService.selectWorker();
                    // Reload with job fetch-joined: poll() is deliberately NOT
                    // transactional (see above), so the detached run's lazy job
                    // proxy cannot be used here.
                    Job job = runRepository.findRunWithJob(run.getId())
                            .map(JobRun::getJob)
                            .orElseThrow(() -> new IllegalStateException("Run vanished: " + run.getId()));
                    jobDispatchService.dispatch(job, worker);
                    // Consume the trigger so this QUEUED row never re-fires:
                    // without this, the same logical run dispatches every tick.
                    try {
                        jobRunService.consumeLegacyDispatch(run.getId());
                    } catch (Exception consumeFailure) {
                        log.warn("Legacy consume failed for run {} (will re-fire next tick)",
                                run.getId(), consumeFailure);
                    }
                } catch (IllegalStateException e) {
                    log.warn("Retry poll: no worker for run {}", run.getId());
                } catch (Exception e) {
                    log.error("Retry poll: dispatch failed for run {}", run.getId(), e);
                }
            }
        } catch (Exception e) {
            metrics.pollError();
            log.error("Retry poll failed", e);
        }
    }

    private void dispatchDurably(Long runId) {
        try {
            dueRunDispatcher.dispatchDueRun(runId);
        } catch (Exception e) {
            log.error("Retry poll: durable dispatch failed for run {}", runId, e);
        }
    }
}
