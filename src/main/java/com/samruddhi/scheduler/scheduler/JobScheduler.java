package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.service.JobDispatchService;
import com.samruddhi.scheduler.service.SchedulingService;
import com.samruddhi.scheduler.service.WorkerSelectionService;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.Optional;
import org.springframework.context.annotation.Profile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.Profile;

@Component
@Profile("scheduler")
public class JobScheduler {
    private static final Logger log =
            LoggerFactory.getLogger(JobScheduler.class);

    private final JobRepository jobRepository;

    private final ScheduleEvaluator scheduleEvaluator;

    private final WorkerSelectionService workerSelectionService;

    private final JobDispatchService jobDispatchService;

    private final SchedulingService schedulingService;

    private final DueRunDispatcher dueRunDispatcher;

    private final String dispatchMode;

    public JobScheduler(
            JobRepository jobRepository,
            ScheduleEvaluator scheduleEvaluator,
            WorkerSelectionService workerSelectionService,
            JobDispatchService jobDispatchService,
            SchedulingService schedulingService,
            DueRunDispatcher dueRunDispatcher,
            @Value("${dispatch.mode:legacy}") String dispatchMode
    ) {

        this.jobRepository = jobRepository;
        this.scheduleEvaluator = scheduleEvaluator;
        this.workerSelectionService = workerSelectionService;
        this.jobDispatchService = jobDispatchService;
        this.schedulingService = schedulingService;
        this.dueRunDispatcher = dueRunDispatcher;
        this.dispatchMode = dispatchMode == null ? "legacy" : dispatchMode.toLowerCase();

    }

    @Scheduled(fixedDelayString = "${scheduler.poll-ms:15000}")
    @SchedulerLock(name = "jobPoll", lockAtMostFor = "50s", lockAtLeastFor = "5s")
    public void runScheduler() {

        try {

            processJobs();

        } catch (Exception ex) {

            log.error(
                    "Scheduler execution failed",
                    ex
            );

        }

    }

    private void processJobs() {

        log.info("Scheduler started... (dispatch.mode={})", dispatchMode);

        int page = 0;
        Page<Job> jobs;
        do {
            jobs = jobRepository.findByStatus(JobStatus.ACTIVE, PageRequest.of(page, 200));
            log.info("Active jobs found: {} (page {})", jobs.getTotalElements(), page);

            for (Job job : jobs.getContent()) {
                processJob(job);
            }
            page++;
        } while (jobs.hasNext());
    }

    private void processJob(Job job) {

            try {

                if (!scheduleEvaluator.isDue(job)) {

                    log.debug(
                            "Skipping job {} because schedule is not due",
                            job.getName()
                    );

                    return;
                }

                // Cutover gates (correction 6): exactly one path executes per mode.
                if ("durable".equals(dispatchMode)) {
                    Optional<JobRun> run = schedulingService.ensureDueRun(job.getId());
                    if (run.isEmpty()) return;
                    dueRunDispatcher.dispatchDueRun(run.get().getId());
                    return;
                }

                if ("shadow".equals(dispatchMode)) {
                    // Materialize the occurrence run for comparison; execution stays legacy.
                    Optional<JobRun> run = schedulingService.ensureDueRun(job.getId());
                    log.info("Shadow compare: job {} legacy-due, run={}", job.getName(),
                            run.map(r -> r.getId() + "/" + r.getOccurrenceKey()).orElse("none"));
                }

                WorkerResponse worker;

                try {

                    worker =
                            workerSelectionService.selectWorker();

                } catch (IllegalStateException ex) {

                    log.warn(
                            "No active worker available for job {}",
                            job.getName()
                    );

                    return;
                }

                log.info(
                        "Dispatching job {} to worker {}",
                        job.getName(),
                        worker.getWorkerName()
                );

                jobDispatchService.dispatch(
                        job,
                        worker
                );

            } catch (Exception ex) {

                log.error(
                        "Failed to process job {}",
                        job.getName(),
                        ex
                );

            }
    }

}