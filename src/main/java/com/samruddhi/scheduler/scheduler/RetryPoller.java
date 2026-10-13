package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.service.JobDispatchService;
import com.samruddhi.scheduler.service.JobRunService;
import com.samruddhi.scheduler.service.WorkerSelectionService;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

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
    private final String dispatchMode;
    private final int batchSize;

    public RetryPoller(JobRunService jobRunService,
                       WorkerSelectionService workerSelectionService,
                       JobDispatchService jobDispatchService,
                       DueRunDispatcher dueRunDispatcher,
                       @Value("${dispatch.mode:legacy}") String dispatchMode,
                       @Value("${scheduler.retry-batch-size:50}") int batchSize) {
        this.jobRunService = jobRunService;
        this.workerSelectionService = workerSelectionService;
        this.jobDispatchService = jobDispatchService;
        this.dueRunDispatcher = dueRunDispatcher;
        this.dispatchMode = dispatchMode == null ? "legacy" : dispatchMode.toLowerCase();
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${scheduler.retry-poller-ms:15000}")
    @SchedulerLock(name = "retryPoll", lockAtMostFor = "50s", lockAtLeastFor = "5s")
    @Transactional
    public void poll() {
        try {
            List<JobRun> due = jobRunService.dueRetries(LocalDateTime.now(), batchSize);
            if (due.isEmpty()) {
                log.debug("Retry poll: nothing due");
                return;
            }
            log.info("Retry poll: {} run(s) due", due.size());
            for (JobRun run : due) {
                if ("durable".equals(dispatchMode)) {
                    // Durable gate: claim → dispatch with claim context → fenced ack.
                    try {
                        dueRunDispatcher.dispatchDueRun(run.getId());
                    } catch (Exception e) {
                        log.error("Retry poll: durable dispatch failed for run {}", run.getId(), e);
                    }
                    continue;
                }
                if ("shadow".equals(dispatchMode)) {
                    log.info("Shadow compare: retry-due run {}/{} would dispatch via durable path",
                            run.getId(), run.getOccurrenceKey());
                }
                try {
                    WorkerResponse worker = workerSelectionService.selectWorker();
                    jobDispatchService.dispatch(run.getJob(), worker);
                } catch (IllegalStateException e) {
                    log.warn("Retry poll: no worker for run {}", run.getId());
                } catch (Exception e) {
                    log.error("Retry poll: dispatch failed for run {}", run.getId(), e);
                }
            }
        } catch (Exception e) {
            log.error("Retry poll failed", e);
        }
    }
}
