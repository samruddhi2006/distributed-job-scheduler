package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.service.JobExecutionOrchestrator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class JobScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(JobScheduler.class);

    private final JobRepository jobRepository;

    private final ScheduleEvaluator scheduleEvaluator;

    private final JobExecutionOrchestrator jobExecutionOrchestrator;

    public JobScheduler(
            JobRepository jobRepository,
            ScheduleEvaluator scheduleEvaluator,
            JobExecutionOrchestrator jobExecutionOrchestrator
    ) {

        this.jobRepository = jobRepository;
        this.scheduleEvaluator = scheduleEvaluator;
        this.jobExecutionOrchestrator = jobExecutionOrchestrator;
    }

    @Scheduled(fixedDelay = 60000)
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

        log.info(
                "Scheduler started..."
        );

        List<Job> activeJobs =
                jobRepository.findByStatus(
                        JobStatus.ACTIVE
                );

        log.info(
                "Active jobs found: {}",
                activeJobs.size()
        );

        for (Job job : activeJobs) {

            if (!scheduleEvaluator.isDue(job)) {

                log.debug(
                        "Skipping job {} because schedule is not due",
                        job.getName()
                );

                continue;
            }

            jobExecutionOrchestrator.execute(job);
        }
    }
}