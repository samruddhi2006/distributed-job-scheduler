package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.JobExecutionResponse;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.worker.JobExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Service
public class JobExecutionOrchestrator {

    private static final Logger log =
            LoggerFactory.getLogger(JobExecutionOrchestrator.class);

    private final JobExecutionService jobExecutionService;

    private final JobExecutorFactory jobExecutorFactory;

    private final JobRepository jobRepository;

    public JobExecutionOrchestrator(
            JobExecutionService jobExecutionService,
            JobExecutorFactory jobExecutorFactory,
            JobRepository jobRepository
    ) {

        this.jobExecutionService = jobExecutionService;
        this.jobExecutorFactory = jobExecutorFactory;
        this.jobRepository = jobRepository;
    }

    public void execute(Job job) {

        log.info(
                "Executing scheduled job: {}",
                job.getName()
        );

        JobExecutionResponse execution =
                jobExecutionService.createExecution(job);

        try {

            JobExecutor executor =
                    jobExecutorFactory.getExecutor(
                            job.getType()
                    );

            executor.execute(job);

            jobExecutionService.markExecutionCompleted(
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

        } catch (Exception ex) {

            jobExecutionService.markExecutionFailed(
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