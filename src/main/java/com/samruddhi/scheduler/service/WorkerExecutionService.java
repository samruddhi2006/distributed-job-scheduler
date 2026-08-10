package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.WorkerJobExecutionRequest;
import com.samruddhi.scheduler.dto.WorkerJobExecutionResponse;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.worker.JobExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("worker")
public class WorkerExecutionService {

    private static final Logger log =
            LoggerFactory.getLogger(WorkerExecutionService.class);

    private final JobRepository jobRepository;

    private final JobExecutorFactory jobExecutorFactory;

    public WorkerExecutionService(
            JobRepository jobRepository,
            JobExecutorFactory jobExecutorFactory
    ) {
        this.jobRepository = jobRepository;
        this.jobExecutorFactory = jobExecutorFactory;
    }

    public WorkerJobExecutionResponse execute(
            WorkerJobExecutionRequest request
    ) {

        log.info(
                "Worker received execution request. jobId={}, executionId={}",
                request.getJobId(),
                request.getExecutionId()
        );

        try {

            Job job =
                    jobRepository.findById(
                            request.getJobId()
                    ).orElseThrow(() ->
                            new ResourceNotFoundException(
                                    "Job not found with id "
                                            + request.getJobId()
                            )
                    );

            log.info(
                    "Executing job {} of type {}",
                    job.getName(),
                    job.getType()
            );

            JobExecutor executor =
                    jobExecutorFactory.getExecutor(
                            job.getType()
                    );

            log.info(
                    "Selected executor {} for job {}",
                    executor.getClass().getSimpleName(),
                    job.getName()
            );

            executor.execute(job);

            log.info(
                    "Job {} executed successfully",
                    job.getName()
            );

            return WorkerJobExecutionResponse.builder()
                    .success(true)
                    .message("Job executed successfully")
                    .build();

        } catch (Exception exception) {

            log.error(
                    "Job execution failed. jobId={}, executionId={}",
                    request.getJobId(),
                    request.getExecutionId(),
                    exception
            );

            return WorkerJobExecutionResponse.builder()
                    .success(false)
                    .message(
                            exception.getMessage() != null
                                    ? exception.getMessage()
                                    : "Job execution failed"
                    )
                    .build();
        }
    }
}
