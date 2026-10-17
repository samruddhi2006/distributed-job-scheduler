package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.CreateJobRequest;
import com.samruddhi.scheduler.dto.JobResponse;
import com.samruddhi.scheduler.dto.PaginatedResponse;
import com.samruddhi.scheduler.dto.UpdateJobRequest;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.repository.JobExecutionRepository;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneId;
import java.util.List;

@Service
public class JobService {
    private final JobRepository jobRepository;
    private final JobExecutionRepository jobExecutionRepository;
    private final JobRunRepository jobRunRepository;
    private final AuditService audit;

    public JobService(JobRepository jobRepository, JobExecutionRepository jobExecutionRepository,
                      JobRunRepository jobRunRepository, AuditService audit){
        this.jobRepository = jobRepository;
        this.jobExecutionRepository = jobExecutionRepository;
        this.jobRunRepository = jobRunRepository;
        this.audit = audit;
    }

    /**
     * Server-paginated job listing (stable id order). Replaces the former
     * unbounded {@code getAllJobs}: job tables grow without bound and the UI
     * must never download the whole table to paginate in the browser.
     */
    public PaginatedResponse<JobResponse> listJobs(JobStatus status,
            com.samruddhi.scheduler.entity.JobType type, String search, int page, int size) {
        if (page < 0) throw new IllegalArgumentException("page must be >= 0");
        if (size < 1 || size > 100) throw new IllegalArgumentException("size must be 1..100");
        String needle = search == null || search.isBlank() ? null : search.strip().toLowerCase();
        org.springframework.data.jpa.domain.Specification<Job> spec = (root, query, cb) -> {
            var predicates = new java.util.ArrayList<jakarta.persistence.criteria.Predicate>();
            if (status != null) predicates.add(cb.equal(root.get("status"), status));
            if (type != null) predicates.add(cb.equal(root.get("type"), type));
            if (needle != null) predicates.add(
                    cb.like(cb.lower(root.get("name")), "%" + needle.replace("%", "\\%") + "%"));
            return cb.and(predicates.toArray(new jakarta.persistence.criteria.Predicate[0]));
        };
        var result = jobRepository.findAll(spec,
                org.springframework.data.domain.PageRequest.of(page, size,
                        org.springframework.data.domain.Sort.by(
                                org.springframework.data.domain.Sort.Direction.ASC, "id")));
        return PaginatedResponse.<JobResponse>builder()
                .items(result.getContent().stream().map(this::mapToResponse).toList())
                .page(page).size(size)
                .totalElements(result.getTotalElements()).totalPages(result.getTotalPages())
                .build();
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

        // History tables reference jobs without cascade: deleting a job that
        // has executions or runs would violate FK constraints. Pause instead;
        // the 409 message says so explicitly.
        if (jobExecutionRepository.existsByJobId(id) || jobRunRepository.existsByJobId(id)) {
            throw new IllegalStateException(
                    "Job " + id + " has execution history and cannot be deleted; pause it instead");
        }

        jobRepository.delete(job);
        audit.audit("job.delete", "job", id, "name=" + job.getName());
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

        audit.audit("job.pause", "job", id, null);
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

        audit.audit("job.resume", "job", id, null);
        return mapToResponse(jobRepository.save(job));
    }

    @Transactional
    public JobResponse createJob(CreateJobRequest request) {

        validateCron(request.getScheduleExpression());
        validateTimezone(request.getTimezone());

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

        audit.audit("job.create", "job", savedJob.getId(), "name=" + request.getName()
                + " type=" + request.getType());
        return mapToResponse(savedJob);
    }

    @Transactional
    public JobResponse updateJob(Long id, UpdateJobRequest request) {

        validateCron(request.getScheduleExpression());
        validateTimezone(request.getTimezone());

        Job job = jobRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Job not found with id " + id
                        )
                );

        if (request.getVersion() != null && !request.getVersion().equals(job.getVersion())) {
            throw new com.samruddhi.scheduler.exception.ConflictException(
                    "Job " + id + " was modified by another request (version "
                            + job.getVersion() + "); reload and retry");
        }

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

        audit.audit("job.update", "job", id, "payloadVersion=" + updatedJob.getPayloadVersion());
        return mapToResponse(updatedJob);
    }

    private void validateCron(String expression) {
        if (expression != null && !CronExpression.isValidExpression(expression)) {
            throw new IllegalArgumentException("Invalid cron scheduleExpression: " + expression);
        }
    }

    private void validateTimezone(String timezone) {
        if (timezone == null || timezone.isBlank()) return;
        try {
            ZoneId.of(timezone.strip());
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid timezone: " + timezone);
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
                .version(job.getVersion())
                .build();
    }
}
