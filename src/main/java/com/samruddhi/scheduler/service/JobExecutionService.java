package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.JobExecutionResponse;
import com.samruddhi.scheduler.entity.ExecutionStatus;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobExecution;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.repository.JobExecutionRepository;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class JobExecutionService {

    private final JobExecutionRepository jobExecutionRepository;


    public JobExecutionService(JobExecutionRepository jobExecutionRepository) {
        this.jobExecutionRepository = jobExecutionRepository;
    }


    public List<JobExecutionResponse> getExecutionsByJobId(Long jobId) {

        return jobExecutionRepository.findByJobId(jobId)
                .stream()
                .map(this::mapToResponse)
                .toList();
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
                .status(execution.getStatus())
                .startTime(execution.getStartTime())
                .endTime(execution.getEndTime())
                .attemptNumber(execution.getAttemptNumber())
                .errorMessage(execution.getErrorMessage())
                .createdAt(execution.getCreatedAt())
                .build();
    }

    public JobExecutionResponse createExecution(Job job) {

        JobExecution execution = JobExecution.builder()
                .job(job)
                .status(ExecutionStatus.RUNNING)
                .attemptNumber(1)
                .build();


        JobExecution savedExecution =
                jobExecutionRepository.save(execution);


        return mapToResponse(savedExecution);
    }
}