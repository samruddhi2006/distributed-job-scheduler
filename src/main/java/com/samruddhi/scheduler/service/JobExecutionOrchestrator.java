package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.JobExecutionResponse;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.Worker;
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
            RetryService retryService
    ) {

        this.jobExecutionService = jobExecutionService;
        this.jobExecutorFactory = jobExecutorFactory;
        this.jobRepository = jobRepository;
        this.retryService = retryService;

    }


    public void execute(
            Job job,
            Worker worker
    ) {


        log.info(
                "Executing scheduled job: {} on worker {}",
                job.getName(),
                worker.getWorkerName()
        );


        JobExecutionResponse execution =
                jobExecutionService.createExecution(
                        job,
                        worker
                );


        executeWithRetry(
                job,
                execution,
                worker
        );

    }



    private void executeWithRetry(
            Job job,
            JobExecutionResponse execution,
            Worker worker
    ) {


        try {


            JobExecutor executor =
                    jobExecutorFactory.getExecutor(
                            job.getType()
                    );


            log.info(
                    "Executing job {} attempt {} on worker {}",
                    job.getName(),
                    execution.getRetryCount() + 1,
                    worker.getWorkerName()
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
                    worker,
                    exception
            );

        }

    }



    private void handleFailure(
            Job job,
            JobExecutionResponse execution,
            Worker worker,
            Exception exception
    ) {


        if (retryService.canRetry(job, execution)) {


            int nextRetry =
                    retryService.getNextRetryCount(execution);



            jobExecutionService.updateRetryCount(
                    execution.getId(),
                    nextRetry
            );



            execution.setRetryCount(nextRetry);



            log.warn(
                    "Retrying job {} on worker {} retry {}/{} (next attempt {})",
                    job.getName(),
                    worker.getWorkerName(),
                    nextRetry,
                    job.getMaxRetries(),
                    nextRetry + 1
            );



            executeWithRetry(
                    job,
                    execution,
                    worker
            );


        } else {


            log.error(
                    "Job {} failed after {} retry attempts on worker {}",
                    job.getName(),
                    execution.getRetryCount(),
                    worker.getWorkerName()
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