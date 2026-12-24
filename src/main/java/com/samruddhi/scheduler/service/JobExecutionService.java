package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.JobExecutionResponse;
import com.samruddhi.scheduler.dto.PaginatedResponse;
import com.samruddhi.scheduler.entity.ExecutionStatus;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobExecution;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.repository.JobExecutionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class JobExecutionService {

    private final JobExecutionRepository jobExecutionRepository;

    public JobExecutionService(JobExecutionRepository jobExecutionRepository) {
        this.jobExecutionRepository = jobExecutionRepository;
    }

    /**
     * Server-paginated legacy history (newest first). Execution tables are
     * append-heavy; callers must not pull unbounded per-job lists.
     */
    public PaginatedResponse<JobExecutionResponse> getExecutionsByJobId(Long jobId, int page, int size) {
        if (page < 0) throw new IllegalArgumentException("page must be >= 0");
        if (size < 1 || size > 100) throw new IllegalArgumentException("size must be 1..100");
        var result = jobExecutionRepository.findByJobId(jobId,
                org.springframework.data.domain.PageRequest.of(page, size,
                        org.springframework.data.domain.Sort.by(
                                org.springframework.data.domain.Sort.Direction.DESC, "id")));
        return PaginatedResponse.<JobExecutionResponse>builder()
                .items(result.getContent().stream().map(this::mapToResponse).toList())
                .page(page).size(size)
                .totalElements(result.getTotalElements()).totalPages(result.getTotalPages())
                .build();
    }

    public JobExecutionResponse getExecutionById(Long id) {

        JobExecution execution = jobExecutionRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Execution not found with id " + id
                        )
                );

        return mapToResponse(execution);
    }


    private JobExecutionResponse mapToResponse(JobExecution execution) {

        return JobExecutionResponse.builder()
                .id(execution.getId())
                .jobId(execution.getJob().getId())
                .workerId(
                        execution.getWorker() != null
                                ? execution.getWorker().getId()
                                : null
                )
                .status(execution.getStatus())
                .startTime(execution.getStartTime())
                .endTime(execution.getEndTime())
                .attemptNumber(execution.getAttemptNumber())
                .errorMessage(execution.getErrorMessage())
                .createdAt(execution.getCreatedAt())
                .retryCount(execution.getRetryCount())
                .build();
    }

    public JobExecutionResponse createExecution(
            Job job,
            Worker worker
    ) {

        JobExecution execution =
                JobExecution.builder()
                        .job(job)
                        .worker(worker)
                        .status(ExecutionStatus.RUNNING)
                        .attemptNumber(1)
                        .retryCount(0)
                        .startTime(LocalDateTime.now())
                        .createdAt(LocalDateTime.now())
                        .build();


        JobExecution savedExecution =
                jobExecutionRepository.save(execution);


        return mapToResponse(savedExecution);
    }

    @Transactional
    public void markExecutionCompleted(Long executionId) {

        JobExecution execution = jobExecutionRepository.findById(executionId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Execution not found with id " + executionId));

        execution.setStatus(ExecutionStatus.COMPLETED);
        execution.setEndTime(LocalDateTime.now());

        jobExecutionRepository.save(execution);
    }

    @Transactional
    public void markExecutionFailed(Long executionId, String errorMessage) {

        JobExecution execution = jobExecutionRepository.findById(executionId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Execution not found with id " + executionId));

        execution.setStatus(ExecutionStatus.FAILED);
        execution.setErrorMessage(errorMessage);
        execution.setEndTime(LocalDateTime.now());

        jobExecutionRepository.save(execution);
    }

    @Transactional
    public void updateRetryCount(
            Long executionId,
            Integer retryCount
    ) {

        JobExecution execution =
                jobExecutionRepository.findById(executionId)
                        .orElseThrow(() ->
                                new ResourceNotFoundException(
                                        "Execution not found with id "
                                                + executionId
                                )
                        );

        execution.setRetryCount(retryCount);

        jobExecutionRepository.save(execution);
    }

    @Transactional
    public JobExecutionResponse moveToNextAttempt(Long executionId) {

        JobExecution execution =
                jobExecutionRepository.findById(executionId)
                        .orElseThrow(() ->
                                new ResourceNotFoundException(
                                        "Execution not found with id "
                                                + executionId
                                )
                        );

        execution.moveToNextAttempt();

        execution.setStatus(ExecutionStatus.RUNNING);
        execution.setEndTime(null);
        execution.setErrorMessage(null);

        JobExecution savedExecution =
                jobExecutionRepository.save(execution);

        return mapToResponse(savedExecution);
    }


}