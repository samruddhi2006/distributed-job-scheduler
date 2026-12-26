package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.CancelJobResponse;
import com.samruddhi.scheduler.dto.CreateJobRequest;
import com.samruddhi.scheduler.dto.JobResponse;
import com.samruddhi.scheduler.dto.PaginatedResponse;
import com.samruddhi.scheduler.dto.UpdateJobRequest;
import com.samruddhi.scheduler.entity.IntervalUnit;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.PublicStatus;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.ScheduleType;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.repository.JobExecutionRepository;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.scheduler.OccurrenceKeyGenerator;
import com.samruddhi.scheduler.scheduler.ScheduleValidator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

@Service
public class JobService {
    private final JobRepository jobRepository;
    private final JobExecutionRepository jobExecutionRepository;
    private final JobRunRepository jobRunRepository;
    private final AuditService audit;
    private final OccurrenceKeyGenerator keys;

    public JobService(JobRepository jobRepository, JobExecutionRepository jobExecutionRepository,
                      JobRunRepository jobRunRepository, AuditService audit,
                      OccurrenceKeyGenerator keys){
        this.jobRepository = jobRepository;
        this.jobExecutionRepository = jobExecutionRepository;
        this.jobRunRepository = jobRunRepository;
        this.audit = audit;
        this.keys = keys;
    }

    /**
     * Server-paginated job listing with allow-listed sorting. Replaces the
     * former unbounded {@code getAllJobs}: job tables grow without bound and
     * the UI must never download the whole table to paginate in the browser.
     */
    public PaginatedResponse<JobResponse> listJobs(JobStatus status,
            com.samruddhi.scheduler.entity.JobType type, String search,
            PublicStatus publicStatus, ScheduleType scheduleType,
            int page, int size, String sort, org.springframework.data.domain.Sort.Direction direction) {
        if (page < 0) throw new IllegalArgumentException("page must be >= 0");
        if (size < 1 || size > 100) throw new IllegalArgumentException("size must be 1..100");
        String needle = search == null || search.isBlank() ? null : search.strip().toLowerCase();
        org.springframework.data.jpa.domain.Specification<Job> spec = (root, query, cb) -> {
            var predicates = new java.util.ArrayList<jakarta.persistence.criteria.Predicate>();
            if (status != null) predicates.add(cb.equal(root.get("status"), status));
            if (type != null) predicates.add(cb.equal(root.get("type"), type));
            if (scheduleType != null) predicates.add(cb.equal(root.get("scheduleType"), scheduleType));
            if (needle != null) predicates.add(
                    cb.like(cb.lower(root.get("name")), "%" + needle.replace("%", "\\%") + "%"));
            if (publicStatus != null) {
                List<JobStatus> mapped = StatusMapper.jobStatusesFor(publicStatus);
                // Job rows carry no execution state; RUNNING/RETRYING/CANCELLED
                // are run-level and therefore select no job at this endpoint.
                predicates.add(mapped.isEmpty() ? cb.disjunction() : root.get("status").in(mapped));
            }
            return cb.and(predicates.toArray(new jakarta.persistence.criteria.Predicate[0]));
        };
        // Allow-list prevents caller-supplied property paths (or typos) from
        // turning into arbitrary JPQL/500s. Unknown values fall back to id.
        java.util.Set<String> sortable = java.util.Set.of(
                "id", "name", "status", "type", "scheduleType",
                "createdAt", "updatedAt", "nextRunAt", "lastExecutedAt");
        String field = sort == null || !sortable.contains(sort) ? "id" : sort;
        var dir = direction == null ? org.springframework.data.domain.Sort.Direction.ASC : direction;
        var result = jobRepository.findAll(spec,
                org.springframework.data.domain.PageRequest.of(page, size,
                        org.springframework.data.domain.Sort.by(dir, field).and(
                                org.springframework.data.domain.Sort.by("id"))));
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

        if (job.getStatus() == JobStatus.COMPLETED || job.getStatus() == JobStatus.FAILED) {
            throw new IllegalStateException(
                    "Job " + id + " is terminal (" + job.getStatus() + ") and cannot be resumed");
        }

        // Recurring jobs resume from now: slots missed while paused are not
        // retroactively materialized; the cursor restarts cleanly at resume time.
        ScheduleType type = job.getScheduleType();
        if (type == ScheduleType.CRON || type == ScheduleType.INTERVAL) {
            rebaseCursor(job, Instant.now());
            job.setScheduleGeneration(nextGeneration(job));
        }

        job.setStatus(JobStatus.ACTIVE);

        audit.audit("job.resume", "job", id, null);
        return mapToResponse(jobRepository.save(job));
    }

    /**
     * Creates a job and, for ONCE jobs, its single durable run in the same
     * transaction. A delayed run is persisted with {@code nextAttemptAt=runAt},
     * so it survives scheduler/worker/app restarts and becomes eligible exactly
     * when due — never from an in-memory timer.
     */
    @Transactional
    public JobResponse createJob(CreateJobRequest request) {

        ScheduleType scheduleType = resolveScheduleType(request);
        String expression = request.getScheduleExpression();
        LocalDateTime runAtUtc = null;
        Integer intervalValue = null;
        IntervalUnit intervalUnit = null;

        switch (scheduleType) {
            case CRON -> {
                if (request.getRunAt() != null || request.getDelay() != null) {
                    throw new IllegalArgumentException("runAt/delay are only valid for ONCE jobs");
                }
                rejectIntervalFields(request.getIntervalValue(), request.getIntervalUnit());
                if (expression == null || expression.isBlank()) {
                    throw new IllegalArgumentException("scheduleExpression is required for CRON jobs");
                }
                expression = expression.strip();
                ScheduleValidator.validateCron(expression);
            }
            case INTERVAL -> {
                if (expression != null && !expression.isBlank()) {
                    throw new IllegalArgumentException(
                            "scheduleExpression is not valid for INTERVAL jobs; use intervalValue and intervalUnit");
                }
                if (request.getRunAt() != null || request.getDelay() != null) {
                    throw new IllegalArgumentException("runAt/delay are only valid for ONCE jobs");
                }
                ScheduleValidator.validateInterval(request.getIntervalValue(), request.getIntervalUnit());
                intervalValue = request.getIntervalValue();
                intervalUnit = request.getIntervalUnit();
                expression = null;
            }
            case ONCE -> {
                if (expression != null && !expression.isBlank()) {
                    throw new IllegalArgumentException(
                            "scheduleExpression is not valid for ONCE jobs; use runAt or delay");
                }
                rejectIntervalFields(request.getIntervalValue(), request.getIntervalUnit());
                expression = null;
                runAtUtc = resolveRunAt(request);
            }
        }
        ScheduleValidator.validateTimezone(request.getTimezone());
        String timezone = request.getTimezone() != null && !request.getTimezone().isBlank()
                ? request.getTimezone().strip() : "UTC";
        String misfirePolicy = ScheduleValidator.normalizeMisfirePolicy(request.getMisfirePolicy());

        Job job = Job.builder()
                .name(request.getName())
                .description(request.getDescription())
                .type(request.getType())
                .scheduleType(scheduleType)
                .scheduleExpression(expression)
                .intervalValue(intervalValue)
                .intervalUnit(intervalUnit)
                .runAt(runAtUtc)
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
                .timezone(timezone)
                .allowOverlap(request.getAllowOverlap() != null ? request.getAllowOverlap() : false)
                .timeoutSeconds(request.getTimeoutSeconds() != null ? request.getTimeoutSeconds() : 30)
                .misfirePolicy(misfirePolicy)
                .build();

        // Persist the initial cursor + next fire time so the due-candidate query
        // selects recurring jobs without a warm-up tick.
        if (scheduleType == ScheduleType.CRON || scheduleType == ScheduleType.INTERVAL) {
            rebaseCursor(job, Instant.now());
        } else {
            job.setNextRunAt(runAtUtc);
        }

        Job savedJob = jobRepository.save(job);

        if (scheduleType == ScheduleType.ONCE) {
            int maxAttempts = (savedJob.getMaxRetries() == null ? 0
                    : Math.max(0, savedJob.getMaxRetries())) + 1;
            JobRun run = JobRun.builder()
                    .job(savedJob)
                    .occurrenceKey("once")
                    .status(RunStatus.QUEUED)
                    .attemptCount(0)
                    .maxAttempts(maxAttempts)
                    .nextAttemptAt(runAtUtc)
                    .build();
            jobRunRepository.save(run);
        }

        audit.audit("job.create", "job", savedJob.getId(), "name=" + request.getName()
                + " type=" + request.getType() + " scheduleType=" + scheduleType
                + (runAtUtc != null ? " runAt=" + runAtUtc : "")
                + (intervalUnit != null ? " interval=" + intervalValue + " " + intervalUnit : ""));
        return mapToResponse(savedJob);
    }

    private ScheduleType resolveScheduleType(CreateJobRequest request) {
        if (request.getScheduleType() != null) {
            return request.getScheduleType();
        }
        if (request.getIntervalValue() != null || request.getIntervalUnit() != null) {
            return ScheduleType.INTERVAL;
        }
        if (request.getRunAt() != null || request.getDelay() != null) {
            return ScheduleType.ONCE;
        }
        if (request.getScheduleExpression() != null && !request.getScheduleExpression().isBlank()) {
            return ScheduleType.CRON;
        }
        // No schedule of any kind -> submit now as a single immediate run.
        return ScheduleType.ONCE;
    }

    private void rejectIntervalFields(Integer intervalValue, IntervalUnit intervalUnit) {
        if (intervalValue != null || intervalUnit != null) {
            throw new IllegalArgumentException("intervalValue/intervalUnit are only valid for INTERVAL jobs");
        }
    }

    /** Resolves a ONCE job's UTC eligible instant, rejecting ambiguous/past input. */
    private LocalDateTime resolveRunAt(CreateJobRequest request) {
        if (request.getRunAt() != null && request.getDelay() != null) {
            throw new IllegalArgumentException("Provide either runAt or delay, not both");
        }
        Instant now = Instant.now();
        Instant target;
        if (request.getRunAt() != null) {
            target = request.getRunAt();
        } else if (request.getDelay() != null) {
            if (request.getDelay() < 0) {
                throw new IllegalArgumentException("delay must be >= 0 seconds");
            }
            target = now.plusSeconds(request.getDelay());
        } else {
            target = now;
        }
        // Allow up to 1s of clock skew between caller and server; anything
        // clearly in the past is a client error, not a silent immediate run.
        if (target.isBefore(now.minusSeconds(1))) {
            throw new IllegalArgumentException("runAt is in the past: " + target);
        }
        if (target.isBefore(now)) {
            target = now;
        }
        return LocalDateTime.ofInstant(target, ZoneOffset.UTC);
    }

    /**
     * Cancels a job: pauses it (no new occurrences), cancels every queued run
     * durably, and requests cooperative cancellation of in-flight runs.
     * Completed/failed jobs are already terminal and cannot be cancelled.
     */
    @Transactional
    public CancelJobResponse cancelJob(Long id) {
        Job job = jobRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Job not found with id " + id));
        if (job.getStatus() == JobStatus.COMPLETED || job.getStatus() == JobStatus.FAILED) {
            throw new IllegalStateException("Job " + id + " is already terminal (" + job.getStatus() + ")");
        }
        job.setStatus(JobStatus.PAUSED);
        jobRepository.save(job);

        int cancelledQueued = 0;
        for (JobRun run : jobRunRepository.findByJobIdAndStatus(id, RunStatus.QUEUED)) {
            run.setStatus(RunStatus.CANCELLED);
            run.setCancelRequested(true);
            run.setNextAttemptAt(null);
            run.setLeaseToken(null);
            run.setOwnerWorker(null);
            jobRunRepository.save(run);
            cancelledQueued++;
        }
        int cancelRequestedRunning = 0;
        for (JobRun run : jobRunRepository.findByJobIdAndStatus(id, RunStatus.RUNNING)) {
            run.setCancelRequested(true);
            jobRunRepository.save(run);
            cancelRequestedRunning++;
        }
        audit.audit("job.cancel", "job", id,
                "queued=" + cancelledQueued + " running=" + cancelRequestedRunning);
        return CancelJobResponse.builder()
                .jobId(id)
                .cancelledQueued(cancelledQueued)
                .cancelRequestedRunning(cancelRequestedRunning)
                .build();
    }

    @Transactional
    public JobResponse updateJob(Long id, UpdateJobRequest request) {

        // Validate caller-supplied timezone before any repository interaction.
        String requestedTimezone = null;
        if (request.getTimezone() != null) {
            requestedTimezone = request.getTimezone().isBlank() ? "UTC" : request.getTimezone().strip();
            ScheduleValidator.validateTimezone(requestedTimezone);
        }

        Job job = jobRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Job not found with id " + id
                        )
                );

        ScheduleType type = job.getScheduleType() == null ? ScheduleType.CRON : job.getScheduleType();
        String newExpression = job.getScheduleExpression();
        Integer newIntervalValue = job.getIntervalValue();
        IntervalUnit newIntervalUnit = job.getIntervalUnit();
        boolean scheduleChanged = false;

        if (type == ScheduleType.ONCE) {
            // Schedule shape is immutable after creation: a ONCE job's single run
            // is already queued with its run_at, and the V13/V14 CHECK forbids
            // adding a cron expression or interval to it.
            if (request.getScheduleExpression() != null && !request.getScheduleExpression().isBlank()) {
                throw new IllegalArgumentException(
                        "ONCE jobs cannot be rescheduled with a cron expression; create a new job");
            }
            rejectIntervalFields(request.getIntervalValue(), request.getIntervalUnit());
        } else if (type == ScheduleType.CRON) {
            if (request.getIntervalValue() != null || request.getIntervalUnit() != null) {
                throw new IllegalArgumentException("intervalValue/intervalUnit are only valid for INTERVAL jobs");
            }
            if (request.getScheduleExpression() == null || request.getScheduleExpression().isBlank()) {
                throw new IllegalArgumentException("scheduleExpression is required for CRON jobs");
            }
            newExpression = request.getScheduleExpression().strip();
            ScheduleValidator.validateCron(newExpression);
            scheduleChanged = !newExpression.equals(job.getScheduleExpression());
        } else { // INTERVAL
            if (request.getScheduleExpression() != null && !request.getScheduleExpression().isBlank()) {
                throw new IllegalArgumentException(
                        "scheduleExpression is not valid for INTERVAL jobs; use intervalValue and intervalUnit");
            }
            if (request.getIntervalValue() == null || request.getIntervalUnit() == null) {
                throw new IllegalArgumentException(
                        "intervalValue and intervalUnit are required for INTERVAL jobs");
            }
            ScheduleValidator.validateInterval(request.getIntervalValue(), request.getIntervalUnit());
            newIntervalValue = request.getIntervalValue();
            newIntervalUnit = request.getIntervalUnit();
            scheduleChanged = !newIntervalValue.equals(job.getIntervalValue())
                    || newIntervalUnit != job.getIntervalUnit();
        }

        String normalizedMisfire = request.getMisfirePolicy() != null
                ? ScheduleValidator.normalizeMisfirePolicy(request.getMisfirePolicy())
                : null;

        if (request.getVersion() != null && !request.getVersion().equals(job.getVersion())) {
            throw new com.samruddhi.scheduler.exception.ConflictException(
                    "Job " + id + " was modified by another request (version "
                            + job.getVersion() + "); reload and retry");
        }

        if (requestedTimezone != null && !requestedTimezone.equals(job.getTimezone())) {
            scheduleChanged = true;
        }

        job.setName(request.getName());
        job.setDescription(request.getDescription());
        job.setType(request.getType());
        if (type == ScheduleType.CRON) {
            job.setScheduleExpression(newExpression);
        } else if (type == ScheduleType.INTERVAL) {
            job.setIntervalValue(newIntervalValue);
            job.setIntervalUnit(newIntervalUnit);
        }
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
        if (requestedTimezone != null) {
            job.setTimezone(requestedTimezone);
        }
        if (request.getAllowOverlap() != null) {
            job.setAllowOverlap(request.getAllowOverlap());
        }
        if (request.getTimeoutSeconds() != null) {
            job.setTimeoutSeconds(request.getTimeoutSeconds());
        }
        if (request.getMisfirePolicy() != null) {
            job.setMisfirePolicy(normalizedMisfire);
        }
        job.setStatus(request.getStatus());

        // Schedule/timezone edits invalidate the old cursor: rebase from now and
        // bump the generation so stale nextRunAt can never suppress the new plan.
        if (scheduleChanged && (type == ScheduleType.CRON || type == ScheduleType.INTERVAL)) {
            rebaseCursor(job, Instant.now());
            job.setScheduleGeneration(nextGeneration(job));
        }

        Job updatedJob = jobRepository.save(job);

        audit.audit("job.update", "job", id, "payloadVersion=" + updatedJob.getPayloadVersion());
        return mapToResponse(updatedJob);
    }

    private static LocalDateTime fromInstant(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private void rebaseCursor(Job job, Instant now) {
        job.setLastSlotAt(fromInstant(now));
        ZoneId zone = keys.zoneOf(job.getTimezone());
        job.setNextRunAt(keys.nextSlotFor(job, zone, now)
                .map(slot -> fromInstant(slot.slot().toInstant()))
                .orElse(null));
    }

    private static long nextGeneration(Job job) {
        return (job.getScheduleGeneration() == null ? 0L : job.getScheduleGeneration()) + 1;
    }

    private JobResponse mapToResponse(Job job) {

        return JobResponse.builder()
                .id(job.getId())
                .name(job.getName())
                .description(job.getDescription())
                .type(job.getType())
                .scheduleType(job.getScheduleType())
                .scheduleExpression(job.getScheduleExpression())
                .intervalValue(job.getIntervalValue())
                .intervalUnit(job.getIntervalUnit())
                .runAt(job.getRunAt())
                .status(job.getStatus())
                .publicStatus(StatusMapper.toPublic(job.getStatus()))
                .maxRetries(job.getMaxRetries())
                .retryDelaySeconds(job.getRetryDelaySeconds())
                .createdAt(job.getCreatedAt())
                .updatedAt(job.getUpdatedAt())
                .lastExecutedAt(job.getLastExecutedAt())
                .lastSlotAt(job.getLastSlotAt())
                .nextRunAt(job.getNextRunAt())
                .payload(job.getPayload())
                .payloadVersion(job.getPayloadVersion())
                .timezone(job.getTimezone())
                .allowOverlap(job.getAllowOverlap())
                .timeoutSeconds(job.getTimeoutSeconds())
                .misfirePolicy(job.getMisfirePolicy())
                .version(job.getVersion())
                .build();
    }
}
