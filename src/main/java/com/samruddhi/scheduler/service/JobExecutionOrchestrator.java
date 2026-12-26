package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.client.WorkerClient;
import com.samruddhi.scheduler.dto.JobExecutionResponse;
import com.samruddhi.scheduler.dto.WorkerJobExecutionRequest;
import com.samruddhi.scheduler.dto.WorkerJobExecutionResponse;
import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.service.WorkerSelectionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Service
public class JobExecutionOrchestrator {

    private static final Logger log =
            LoggerFactory.getLogger(JobExecutionOrchestrator.class);

    private final JobExecutionService jobExecutionService;
    private final JobRepository jobRepository;
    private final RetryService retryService;
    private final WorkerClient workerClient;
    private final WorkerSelectionService workerSelectionService;

    public JobExecutionOrchestrator(
            JobExecutionService jobExecutionService,
            JobRepository jobRepository,
            RetryService retryService,
            WorkerClient workerClient,
            WorkerSelectionService workerSelectionService
    ) {
        this.jobExecutionService = jobExecutionService;
        this.jobRepository = jobRepository;
        this.retryService = retryService;
        this.workerClient = workerClient;
        this.workerSelectionService = workerSelectionService;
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

        log.info(
                "Created execution {} for job {} on worker {}",
                execution.getId(),
                job.getName(),
                worker.getWorkerName()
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

        Long excludedWorkerId = worker.getId();

        WorkerResponse selectedWorkerResponse = workerSelectionService.selectWorker(
                job.getType(), excludedWorkerId
        );

        // Convert WorkerResponse DTO to Worker entity (fields are compatible)
        Worker selectedWorker = Worker.builder()
                .id(selectedWorkerResponse.getId())
                .workerName(selectedWorkerResponse.getWorkerName())
                .host(selectedWorkerResponse.getHost())
                .port(selectedWorkerResponse.getPort())
                .status(selectedWorkerResponse.getStatus())
                .capabilities(selectedWorkerResponse.getCapabilities())
                .softwareVersion(selectedWorkerResponse.getSoftwareVersion())
                .maxConcurrency(selectedWorkerResponse.getMaxConcurrency())
                .build();

        log.info(
                "Sending job {} execution {} attempt {} retry {} to worker {} at {}:{}, excluding failed worker {}",
                job.getName(),
                execution.getId(),
                execution.getAttemptNumber(),
                execution.getRetryCount(),
                selectedWorker.getWorkerName(),
                selectedWorker.getHost(),
                selectedWorker.getPort(),
                worker.getWorkerName()
        );


        WorkerJobExecutionRequest request =
                WorkerJobExecutionRequest.builder()
                        .jobId(job.getId())
                        .executionId(execution.getId())
                        .build();


        try {

            WorkerJobExecutionResponse response =
                    workerClient.executeJob(
                            selectedWorker,
                            request
                    );


            if (response == null || !response.isSuccess()) {

                throw new IllegalStateException(
                        response != null
                                ? response.getMessage()
                                : "Worker returned empty response"
                );
            }

            jobExecutionService.markExecutionCompleted(
                    execution.getId()
            );

            job.setLastExecutedAt(
                    LocalDateTime.now()
            );

            jobRepository.save(job);

            log.info(
                    "Job completed successfully: {} on worker {}",
                    job.getName(),
                    selectedWorker.getWorkerName()
            );

        } catch (Exception exception) {

            handleFailure(
                    job,
                    execution,
                    selectedWorker,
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

        log.error(
                "Job {} failed on worker {}: {}",
                job.getName(),
                worker.getWorkerName(),
                exception.getMessage()
        );

        if (retryService.canRetry(job, execution)) {

            int nextRetryCount =
                    retryService.getNextRetryCount(
                            execution
                    );

            log.warn(
                    "Retrying job {}. Attempt: {}, Retry count: {}",
                    job.getName(),
                    execution.getAttemptNumber() + 1,
                    nextRetryCount
            );

            JobExecutionResponse nextAttempt =
                    jobExecutionService.moveToNextAttempt(
                            execution.getId()
                    );

            executeWithRetry(
                    job,
                    nextAttempt,
                    worker
            );

            return;
        }

        log.error(
                "Job {} failed permanently after {} retries",
                job.getName(),
                execution.getRetryCount()
        );

        jobExecutionService.markExecutionFailed(
                execution.getId(),
                exception.getMessage()
        );
    }
}