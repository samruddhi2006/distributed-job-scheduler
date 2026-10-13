package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.service.JobDispatchService;
import com.samruddhi.scheduler.service.WorkerSelectionService;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.List;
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

    public JobScheduler(
            JobRepository jobRepository,
            ScheduleEvaluator scheduleEvaluator,
            WorkerSelectionService workerSelectionService,
            JobDispatchService jobDispatchService
    ) {

        this.jobRepository = jobRepository;
        this.scheduleEvaluator = scheduleEvaluator;
        this.workerSelectionService = workerSelectionService;
        this.jobDispatchService = jobDispatchService;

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

        log.info("Scheduler started...");

        List<Job> activeJobs =
                jobRepository.findByStatus(JobStatus.ACTIVE);

        log.info(
                "Active jobs found: {}",
                activeJobs.size()
        );

        for (Job job : activeJobs) {

            try {

                if (!scheduleEvaluator.isDue(job)) {

                    log.debug(
                            "Skipping job {} because schedule is not due",
                            job.getName()
                    );

                    continue;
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

                    continue;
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

}