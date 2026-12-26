package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.ScheduleType;
import com.samruddhi.scheduler.metrics.SchedulerMetrics;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.service.JobDispatchService;
import com.samruddhi.scheduler.service.SchedulingService;
import com.samruddhi.scheduler.service.WorkerSelectionService;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

@Component
@Profile("scheduler")
public class JobScheduler {
    private static final Logger log =
            LoggerFactory.getLogger(JobScheduler.class);

    private static final List<ScheduleType> RECURRING_TYPES =
            List.of(ScheduleType.CRON, ScheduleType.INTERVAL);

    private final JobRepository jobRepository;

    private final ScheduleEvaluator scheduleEvaluator;

    private final WorkerSelectionService workerSelectionService;

    private final JobDispatchService jobDispatchService;

    private final SchedulingService schedulingService;

    private final SchedulerMetrics metrics;

    private final String dispatchMode;

    private final JobRunRepository runRepository;

    /** Shadow-mode backlog bound per job (undispatched QUEUED rows). */
    private final int shadowMaxQueued;

    /** Upper bound on legacy poll work per tick (pages × 200 jobs). */
    static final int MAX_PAGES_PER_TICK = 5;

    private enum Outcome { CREATED, DISPATCHED, NOOP }

    public JobScheduler(
            JobRepository jobRepository,
            ScheduleEvaluator scheduleEvaluator,
            WorkerSelectionService workerSelectionService,
            JobDispatchService jobDispatchService,
            SchedulingService schedulingService,
            SchedulerMetrics metrics,
            JobRunRepository runRepository,
            @Value("${dispatch.mode:legacy}") String dispatchMode,
            @Value("${scheduler.shadow-max-queued:20}") int shadowMaxQueued
    ) {

        this.jobRepository = jobRepository;
        this.scheduleEvaluator = scheduleEvaluator;
        this.workerSelectionService = workerSelectionService;
        this.jobDispatchService = jobDispatchService;
        this.schedulingService = schedulingService;
        this.metrics = metrics;
        this.runRepository = runRepository;
        this.dispatchMode = dispatchMode == null ? "legacy" : dispatchMode.toLowerCase();
        this.shadowMaxQueued = Math.max(1, shadowMaxQueued);

    }

    @Scheduled(fixedDelayString = "${scheduler.poll-ms:15000}")
    @SchedulerLock(name = "jobPoll", lockAtMostFor = "50s", lockAtLeastFor = "5s")
    public void runScheduler() {

        try {

            processJobs();

        } catch (Exception ex) {

            metrics.pollError();
            log.error(
                    "Scheduler execution failed",
                    ex
            );

        }

    }

    private void processJobs() {

        Instant cycleStart = Instant.now();
        LocalDateTime nowUtc = LocalDateTime.ofInstant(cycleStart, ZoneOffset.UTC);
        log.debug("Scheduler cycle started (dispatch.mode={}, now={})", dispatchMode, nowUtc);

        int due = 0;
        int created = 0;
        int dispatched = 0;
        int deferred = 0;
        int errors = 0;

        // Bounded + deterministic: a fixed page size with id ordering keeps each
        // tick's work predictable, and the page cap guarantees the poll fits
        // inside its ShedLock window instead of growing unboundedly with the
        // job table. Only due candidates (next_run_at <= now or unset) are
        // loaded, using idx_jobs_due_schedule. Leftovers are picked up next tick.
        int page = 0;
        Page<Job> jobs;
        do {
            jobs = jobRepository.findDueSchedulingCandidates(
                    JobStatus.ACTIVE, RECURRING_TYPES, nowUtc,
                    PageRequest.of(page, 200, Sort.by(Sort.Direction.ASC, "id")));

            for (Job job : jobs.getContent()) {
                due++;
                try {
                    switch (processJob(job)) {
                        case CREATED -> created++;
                        case DISPATCHED -> dispatched++;
                        case NOOP -> deferred++;
                    }
                } catch (Exception ex) {
                    errors++;
                    log.error("Failed to process job {}", job.getName(), ex);
                }
            }
            page++;
        } while (jobs.hasNext() && page < MAX_PAGES_PER_TICK);
        if (page >= MAX_PAGES_PER_TICK && jobs.hasNext()) {
            log.warn("Scheduler tick capped at {} candidate jobs; remainder deferred to next tick",
                    MAX_PAGES_PER_TICK * 200);
        }

        log.info("Scheduler cycle complete (dispatch.mode={}): due={}, created={}, dispatched={}, deferred={}, errors={}",
                dispatchMode, due, created, dispatched, deferred, errors);
    }

    private Outcome processJob(Job job) {

        // Durable mode: the due-candidate query + cursor math inside
        // SchedulingService are authoritative. Never gate on the server-local
        // ScheduleEvaluator, and never dispatch from this loop.
        // Durable note (Phase 2 finding): this tick ONLY materializes the run.
        // Dispatch belongs solely to RetryPoller: letting both loops dispatch
        // the same QUEUED run re-claims it mid-flight, so workers reject every
        // attempt as stale and attempts burn without progress.
        if ("durable".equals(dispatchMode)) {
            Optional<JobRun> run = schedulingService.ensureDueRun(job.getId());
            log.debug("Durable run materialized for job {}: {}", job.getName(),
                    run.map(r -> r.getId() + "/" + r.getOccurrenceKey()).orElse("none"));
            return run.isPresent() ? Outcome.CREATED : Outcome.NOOP;
        }

        if (!scheduleEvaluator.isDue(job)) {
            log.debug("Skipping job {} because schedule is not due", job.getName());
            return Outcome.NOOP;
        }

        if ("shadow".equals(dispatchMode)) {
            // Materialize the occurrence run for comparison; execution stays legacy.
            // Bound the shadow backlog: shadow rows are never dispatched, so
            // without a cap every due slot would pile up QUEUED rows forever.
            long shadowQueued = runRepository.countByJobIdAndStatus(job.getId(), RunStatus.QUEUED);
            if (shadowQueued >= shadowMaxQueued) {
                log.warn("Shadow backlog capped for job {} ({} QUEUED runs waiting, oldest-first comparison continues on drain)",
                        job.getName(), shadowQueued);
            } else {
                Optional<JobRun> run = schedulingService.ensureDueRun(job.getId());
                log.info("Shadow compare: job {} legacy-due, run={}", job.getName(),
                        run.map(r -> r.getId() + "/" + r.getOccurrenceKey()).orElse("none"));
            }
        }

        WorkerResponse worker;
        try {
            worker = workerSelectionService.selectWorker();
        } catch (IllegalStateException ex) {
            log.warn("No active worker available for job {}", job.getName());
            return Outcome.NOOP;
        }

        log.info("Dispatching job {} to worker {}", job.getName(), worker.getWorkerName());
        jobDispatchService.dispatch(job, worker);
        return Outcome.DISPATCHED;
    }

}
