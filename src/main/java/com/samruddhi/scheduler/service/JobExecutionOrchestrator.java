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
    private final RetryService retryService;


    public JobExecutionOrchestrator(
            JobExecutionService jobExecutionService,
            JobExecutorFactory jobExecutorFactory,
            JobRepository jobRepository,
            RetryService retryService) {

        this.jobExecutionService = jobExecutionService;
        this.jobExecutorFactory = jobExecutorFactory;
        this.jobRepository = jobRepository;
        this.retryService = retryService;
    }


    public void execute(Job job) {

        log.info(
                "Executing scheduled job: {}",
                job.getName()
        );


        JobExecutionResponse execution =
                jobExecutionService.createExecution(job);


        executeWithRetry(job, execution);

    }



    private void executeWithRetry(
            Job job,
            JobExecutionResponse execution) {


        try {

            JobExecutor executor =
                    jobExecutorFactory.getExecutor(
                            job.getType()
                    );


            log.info(
                    "Executing job {} attempt {}",
                    job.getName(),
                    execution.getRetryCount() + 1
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


        } catch (Exception exception) {


            handleFailure(
                    job,
                    execution,
                    exception
            );

        }

    }



    private void handleFailure(
            Job job,
            JobExecutionResponse execution,
            Exception exception) {


        if (retryService.canRetry(job, execution)) {


            int nextRetry =
                    retryService.getNextRetryCount(execution);


            jobExecutionService.updateRetryCount(
                    execution.getId(),
                    nextRetry
            );


            execution.setRetryCount(nextRetry);


            log.warn(
                    "Retrying job {} retry {}/{} (next execution attempt {})",
                    job.getName(),
                    nextRetry,
                    job.getMaxRetries(),
                    nextRetry + 1
            );

            executeWithRetry(
                    job,
                    execution
            );


        } else {


            log.error(
                    "Job {} failed after {} retry attempts",
                    job.getName(),
                    execution.getRetryCount()
            );


            jobExecutionService.markExecutionFailed(
                    execution.getId(),
                    exception.getMessage() != null
                            ? exception.getMessage()
                            : "Unknown execution failure"
            );

        }

    }

}