package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.CreateJobRequest;
import com.samruddhi.scheduler.dto.JobResponse;
import com.samruddhi.scheduler.dto.UpdateJobRequest;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.repository.JobRepository;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class JobService {
    private final JobRepository jobRepository;
    private final AuditService audit;

    public JobService(JobRepository jobRepository, AuditService audit){
        this.jobRepository = jobRepository;
        this.audit = audit;
    }

    public List<JobResponse> getAllJobs() {

        return jobRepository.findAll()
                .stream()
                .map(this::mapToResponse)
                .toList();
    }
    public JobResponse getJobById(Long id) {

        Job job = jobRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Job not found with id " + id
                        )
                );

        return mapToResponse(job);
    }

    @Transactional
    public void deleteJob(Long id){

        Job job = jobRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Job not found with id " + id
                        )
                );

        jobRepository.delete(job);
        audit.audit("job.delete", "jobId=" + id + " name=" + job.getName());
    }

    @Transactional
    public JobResponse pauseJob(Long id){

        Job job = jobRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Job not found with id " + id
                        )
                );

        job.setStatus(JobStatus.PAUSED);

        audit.audit("job.pause", "jobId=" + id);
        return mapToResponse(jobRepository.save(job));
    }

    @Transactional
    public JobResponse resumeJob(Long id){

        Job job = jobRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Job not found with id " + id
                        )
                );

        job.setStatus(JobStatus.ACTIVE);

        audit.audit("job.resume", "jobId=" + id);
        return mapToResponse(jobRepository.save(job));
    }

    @Transactional
    public JobResponse createJob(CreateJobRequest request) {

        validateCron(request.getScheduleExpression());

        Job job = Job.builder()
                .name(request.getName())
                .description(request.getDescription())
                .type(request.getType())
                .scheduleExpression(request.getScheduleExpression())
                .status(request.getStatus())
                .maxRetries(
                        request.getMaxRetries() != null
                                ? request.getMaxRetries()
                                : 3
                )
                .retryDelaySeconds(
                        request.getRetryDelaySeconds() != null
                                ? request.getRetryDelaySeconds()
                                : 60
                )
                .payload(request.getPayload())
                .timezone(request.getTimezone() != null ? request.getTimezone() : "UTC")
                .allowOverlap(request.getAllowOverlap() != null ? request.getAllowOverlap() : false)
                .timeoutSeconds(request.getTimeoutSeconds() != null ? request.getTimeoutSeconds() : 30)
                .build();

        Job savedJob = jobRepository.save(job);

        audit.audit("job.create", "jobId=" + savedJob.getId() + " name=" + request.getName()
                + " type=" + request.getType());
        return mapToResponse(savedJob);
    }

    @Transactional
    public JobResponse updateJob(Long id, UpdateJobRequest request) {

        validateCron(request.getScheduleExpression());

        Job job = jobRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Job not found with id " + id
                        )
                );

        job.setName(request.getName());
        job.setDescription(request.getDescription());
        job.setType(request.getType());
        job.setScheduleExpression(request.getScheduleExpression());
        if (request.getMaxRetries() != null) {
            job.setMaxRetries(request.getMaxRetries());
        }

        if (request.getRetryDelaySeconds() != null) {
            job.setRetryDelaySeconds(request.getRetryDelaySeconds());
        }
        if (request.getPayload() != null) {
            job.setPayload(request.getPayload());
            job.setPayloadVersion(job.getPayloadVersion() == null ? 1 : job.getPayloadVersion() + 1);
        }
        if (request.getTimezone() != null) {
            job.setTimezone(request.getTimezone());
        }
        if (request.getAllowOverlap() != null) {
            job.setAllowOverlap(request.getAllowOverlap());
        }
        if (request.getTimeoutSeconds() != null) {
            job.setTimeoutSeconds(request.getTimeoutSeconds());
        }
        job.setStatus(request.getStatus());

        Job updatedJob = jobRepository.save(job);

        audit.audit("job.update", "jobId=" + id + " payloadVersion=" + updatedJob.getPayloadVersion());
        return mapToResponse(updatedJob);
    }

    private void validateCron(String expression) {
        if (expression != null && !CronExpression.isValidExpression(expression)) {
            throw new IllegalArgumentException("Invalid cron scheduleExpression: " + expression);
        }
    }

    private JobResponse mapToResponse(Job job) {

        return JobResponse.builder()
                .id(job.getId())
                .name(job.getName())
                .description(job.getDescription())
                .type(job.getType())
                .scheduleExpression(job.getScheduleExpression())
                .status(job.getStatus())
                .maxRetries(job.getMaxRetries())
                .retryDelaySeconds(job.getRetryDelaySeconds())
                .createdAt(job.getCreatedAt())
                .updatedAt(job.getUpdatedAt())
                .lastExecutedAt(job.getLastExecutedAt())
                .payload(job.getPayload())
                .payloadVersion(job.getPayloadVersion())
                .timezone(job.getTimezone())
                .allowOverlap(job.getAllowOverlap())
                .timeoutSeconds(job.getTimeoutSeconds())
                .build();
    }
}
