package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.dto.JobExecutionResponse;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.service.JobExecutionService;
import com.samruddhi.scheduler.service.JobExecutorFactory;
import com.samruddhi.scheduler.worker.JobExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

@Component
public class JobScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(JobScheduler.class);


    private final JobRepository jobRepository;

    private final JobExecutionService jobExecutionService;

    private final JobExecutorFactory jobExecutorFactory;

    private final ScheduleEvaluator scheduleEvaluator;


    public JobScheduler(
            JobRepository jobRepository,
            JobExecutionService jobExecutionService,
            JobExecutorFactory jobExecutorFactory,
            ScheduleEvaluator scheduleEvaluator
    ) {

        this.jobRepository = jobRepository;
        this.jobExecutionService = jobExecutionService;
        this.jobExecutorFactory = jobExecutorFactory;
        this.scheduleEvaluator = scheduleEvaluator;
    }


    @Scheduled(fixedDelay = 60000)
    public void runScheduler() {

        try {

            processJobs();

        }
        catch (Exception ex) {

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


            log.info(
                    "Executing scheduled job: {}",
                    job.getName()
            );


            JobExecutionResponse execution =
                    jobExecutionService
                            .createExecution(job);


            try {


                JobExecutor executor =
                        jobExecutorFactory
                                .getExecutor(
                                        job.getType()
                                );


                executor.execute(job);


                jobExecutionService
                        .markExecutionCompleted(
                                execution.getId()
                        );


                job.setLastExecutedAt(
                        LocalDateTime.now()
                );


                jobRepository.save(job);


                log.info(
                        "Job completed successfully: {}",
                        job.getName()
                );


            }
            catch (Exception ex) {


                jobExecutionService
                        .markExecutionFailed(
                                execution.getId(),
                                ex.getMessage() != null
                                        ? ex.getMessage()
                                        : "Unknown execution failure"
                        );


                log.error(
                        "Job execution failed for job: {}",
                        job.getName(),
                        ex
                );
            }
        }
    }
}