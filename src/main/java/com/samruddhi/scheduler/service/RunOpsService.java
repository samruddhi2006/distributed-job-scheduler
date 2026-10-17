package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.JobAttemptResponse;
import com.samruddhi.scheduler.dto.JobAttemptSummary;
import com.samruddhi.scheduler.dto.JobRunResponse;
import com.samruddhi.scheduler.dto.PaginatedResponse;
import com.samruddhi.scheduler.entity.AttemptStatus;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobAttempt;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.repository.JobAttemptRepository;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.scheduler.OccurrenceKeyGenerator;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Manual run operations on the durable model. Retrying requeues the SAME run
 * (same identity, new attempt); rerunning is a fresh manual trigger (new
 * identity) via {@link #triggerManual}.
 */
@Service
public class RunOpsService {

    static final int MAX_PAGE_SIZE = 100;

    private final JobRepository jobRepository;
    private final JobRunRepository runRepository;
    private final JobAttemptRepository attemptRepository;
    private final OccurrenceKeyGenerator keys;
    private final AuditService audit;

    public RunOpsService(JobRepository jobRepository, JobRunRepository runRepository,
                         JobAttemptRepository attemptRepository, OccurrenceKeyGenerator keys,
                         AuditService audit) {
        this.jobRepository = jobRepository;
        this.runRepository = runRepository;
        this.attemptRepository = attemptRepository;
        this.keys = keys;
        this.audit = audit;
    }

    /**
     * Manually triggers a run outside the cron schedule. Idempotent under a
     * client-supplied key: repeats return the existing run instead of creating
     * a duplicate (2026-PLAN §6).
     *
     * <p>Deliberately NOT transactional as a whole (see
     * {@code JobRunService.getOrCreateRun}): the idempotency race must roll
     * back only the failed INSERT, never the caller's transaction.
     */
    public Triggered triggerManual(Long jobId, String payloadOverride, String idempotencyKey, String actor) {
        Job job = jobRepository.findById(jobId)
                .orElseThrow(() -> new ResourceNotFoundException("Job not found with id " + jobId));
        if (job.getStatus() != JobStatus.ACTIVE) {
            throw new IllegalArgumentException("Job " + jobId + " is not ACTIVE (status=" + job.getStatus() + ")");
        }
        String key = idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.strip();
        if (key != null) {
            Optional<JobRun> existing = runRepository.findByIdempotencyKey(key);
            if (existing.isPresent()) return new Triggered(existing.get(), false);
        }
        int maxAttempts = (job.getMaxRetries() == null ? 0 : Math.max(0, job.getMaxRetries())) + 1;
        try {
            JobRun run = JobRun.builder()
                    .job(job)
                    .occurrenceKey(keys.manualKey())
                    .status(RunStatus.QUEUED)
                    .attemptCount(0)
                    .maxAttempts(maxAttempts)
                    .nextAttemptAt(LocalDateTime.now())
                    .idempotencyKey(key)
                    .runPayload(payloadOverride)
                    .build();
            JobRun saved = runRepository.saveAndFlush(run);
            audit.audit(actor, "run.trigger", "run", saved.getId(), "jobId=" + jobId);
            return new Triggered(saved, true);
        } catch (DataIntegrityViolationException e) {
            // Lost idempotency race: return the winner's run.
            if (key != null) {
                return new Triggered(runRepository.findByIdempotencyKey(key).orElseThrow(() -> e), false);
            }
            throw e;
        }
    }

    /**
     * Reruns a job as a brand-new manual run (new identity), optionally carrying
     * over the source run's payload override. Unlike {@link #retryRun}, this
     * never touches the source run's state or history. Read-only itself; the
     * insert happens in {@link #triggerManual}'s own transaction.
     */
    public Triggered rerun(Long sourceRunId, String idempotencyKey, String actor) {
        JobRun source = runRepository.findById(sourceRunId)
                .orElseThrow(() -> new ResourceNotFoundException("Run not found with id " + sourceRunId));
        Long jobId = source.getJob() != null ? source.getJob().getId() : null;
        if (jobId == null) {
            throw new IllegalStateException("Source run " + sourceRunId + " has no job; cannot rerun");
        }
        return triggerManual(jobId, source.getRunPayload(), idempotencyKey, actor);
    }

    /** Requeues an eligible FAILED/CANCELLED run for another attempt (same identity). */
    @Transactional
    public JobRun retryRun(Long runId, String actor) {
        JobRun run = runRepository.findById(runId)
                .orElseThrow(() -> new ResourceNotFoundException("Run not found with id " + runId));
        if (run.getStatus() != RunStatus.FAILED && run.getStatus() != RunStatus.CANCELLED) {
            throw new IllegalStateException("Run " + runId + " is " + run.getStatus() + "; only FAILED/CANCELLED runs can be retried");
        }
        int attempts = run.getAttemptCount() == null ? 0 : run.getAttemptCount();
        if (attempts >= run.getMaxAttempts()) {
            throw new IllegalStateException("Run " + runId + " exhausted its attempts (" + attempts + "/" + run.getMaxAttempts() + ")");
        }
        run.setStatus(RunStatus.QUEUED);
        run.setNextAttemptAt(LocalDateTime.now());
        run.setLeaseToken(null);
        run.setOwnerWorker(null);
        run.setCancelRequested(false);
        JobRun saved = runRepository.save(run);
        audit.audit(actor, "run.retry", "run", runId, null);
        return saved;
    }

    /**
     * Cancels a run. QUEUED stops durably. RUNNING only requests cancellation:
     * renewals are revoked and the worker/reconciler converge it to CANCELLED,
     * but an in-flight external side effect may still complete.
     */
    @Transactional
    public Canceled cancelRun(Long runId, String actor) {
        JobRun run = runRepository.findById(runId)
                .orElseThrow(() -> new ResourceNotFoundException("Run not found with id " + runId));
        if (run.getStatus() == RunStatus.SUCCEEDED || run.getStatus() == RunStatus.FAILED
                || run.getStatus() == RunStatus.CANCELLED) {
            throw new IllegalStateException("Run " + runId + " is already terminal (" + run.getStatus() + ")");
        }
        RunStatus from = run.getStatus();
        boolean mayContinue = false;
        if (run.getStatus() == RunStatus.RUNNING) {
            run.setCancelRequested(true);
            mayContinue = true;
        } else {
            run.setStatus(RunStatus.CANCELLED);
            run.setNextAttemptAt(null);
        }
        JobRun saved = runRepository.save(run);
        audit.audit(actor, "run.cancel", "run", runId, "from=" + from);
        return new Canceled(saved, mayContinue);
    }

    @Transactional(readOnly = true)
    public JobRun getRun(Long runId) {
        return runRepository.findById(runId)
                .orElseThrow(() -> new ResourceNotFoundException("Run not found with id " + runId));
    }

    @Transactional(readOnly = true)
    public PaginatedResponse<JobRunResponse> searchRuns(RunStatus status, Long jobId, Long workerId,
                                                        LocalDateTime from, LocalDateTime to,
                                                        int page, int size) {
        if (page < 0) throw new IllegalArgumentException("page must be >= 0");
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be 1.." + MAX_PAGE_SIZE);
        }
        // Specifications, not `(:x is null or …)` JPQL: PostgreSQL cannot infer
        // the bind type of a null enum parameter (SQLState 42P18), so optional
        // filters are added as predicates only when present — never bound null.
        org.springframework.data.jpa.domain.Specification<JobRun> spec = (root, query, cb) -> {
            var predicates = new java.util.ArrayList<jakarta.persistence.criteria.Predicate>();
            if (status != null) predicates.add(cb.equal(root.get("status"), status));
            if (jobId != null) predicates.add(cb.equal(root.get("job").get("id"), jobId));
            if (workerId != null) predicates.add(cb.equal(root.get("ownerWorker").get("id"), workerId));
            if (from != null) predicates.add(
                    cb.greaterThanOrEqualTo(root.get("createdAt").as(LocalDateTime.class), from));
            if (to != null) predicates.add(
                    cb.lessThanOrEqualTo(root.get("createdAt").as(LocalDateTime.class), to));
            return cb.and(predicates.toArray(new jakarta.persistence.criteria.Predicate[0]));
        };
        Page<JobRun> result = runRepository.findAll(spec,
                PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))));
        List<JobRunResponse> items = result.getContent().stream().map(this::toResponse).toList();
        return PaginatedResponse.<JobRunResponse>builder()
                .items(items).page(page).size(size)
                .totalElements(result.getTotalElements()).totalPages(result.getTotalPages())
                .build();
    }

    @Transactional(readOnly = true)
    public PaginatedResponse<JobAttemptSummary> searchAttempts(AttemptStatus status, Long jobId, Long workerId,
                                                               LocalDateTime from, LocalDateTime to,
                                                               int page, int size) {
        if (page < 0) throw new IllegalArgumentException("page must be >= 0");
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be 1.." + MAX_PAGE_SIZE);
        }
        // Null-safe specifications (see searchRuns): the time range applies to
        // completion time; in-flight attempts (no end yet) always match.
        org.springframework.data.jpa.domain.Specification<JobAttempt> attemptSpec = (root, query, cb) -> {
            var predicates = new java.util.ArrayList<jakarta.persistence.criteria.Predicate>();
            if (status != null) predicates.add(cb.equal(root.get("status"), status));
            if (jobId != null) predicates.add(cb.equal(root.get("run").get("job").get("id"), jobId));
            if (workerId != null) predicates.add(cb.equal(root.get("worker").get("id"), workerId));
            var endedAt = root.get("endedAt").as(LocalDateTime.class);
            if (from != null) predicates.add(cb.or(cb.isNull(endedAt), cb.greaterThanOrEqualTo(endedAt, from)));
            if (to != null) predicates.add(cb.or(cb.isNull(endedAt), cb.lessThanOrEqualTo(endedAt, to)));
            return cb.and(predicates.toArray(new jakarta.persistence.criteria.Predicate[0]));
        };
        Page<JobAttempt> result = attemptRepository.findAll(attemptSpec,
                PageRequest.of(page, size, Sort.by(Sort.Order.desc("endedAt"), Sort.Order.desc("id"))));
        List<JobAttemptSummary> items = result.getContent().stream().map(a -> {
            Long durationMs = null;
            if (a.getStartedAt() != null && a.getEndedAt() != null && !a.getEndedAt().isBefore(a.getStartedAt())) {
                durationMs = java.time.Duration.between(a.getStartedAt(), a.getEndedAt()).toMillis();
            }
            return JobAttemptSummary.builder()
                    .id(a.getId())
                    .runId(a.getRun() != null ? a.getRun().getId() : null)
                    .jobId(a.getRun() != null && a.getRun().getJob() != null
                            ? a.getRun().getJob().getId() : null)
                    .attemptNumber(a.getAttemptNumber())
                    .workerId(a.getWorker() != null ? a.getWorker().getId() : null)
                    .status(a.getStatus())
                    .startedAt(a.getStartedAt())
                    .endedAt(a.getEndedAt())
                    .durationMs(durationMs)
                    .build();
        }).toList();
        return PaginatedResponse.<JobAttemptSummary>builder()
                .items(items).page(page).size(size)
                .totalElements(result.getTotalElements()).totalPages(result.getTotalPages())
                .build();
    }

    @Transactional(readOnly = true)
    public List<JobAttemptResponse> listAttempts(Long runId) {
        getRun(runId);
        return attemptRepository.findByRunIdOrderByAttemptNumberAsc(runId).stream()
                .map(this::toAttemptResponse).toList();
    }

    /**
     * Builds the API response. Read-only transactional so lazy associations
     * ({@code job}, {@code ownerWorker}) resolve safely instead of relying on
     * identifier-only proxy access from detached entities.
     */
    @Transactional(readOnly = true)
    public JobRunResponse toResponse(JobRun run) {
        List<JobAttempt> attempts = attemptRepository.findByRunIdOrderByAttemptNumberAsc(run.getId());
        String failureReason = attempts.stream()
                .reduce((first, second) -> second)
                .map(JobAttempt::getError).orElse(null);
        Long durationMs = null;
        if (!attempts.isEmpty()) {
            LocalDateTime start = attempts.get(0).getStartedAt();
            LocalDateTime end = attempts.get(attempts.size() - 1).getEndedAt();
            if (start != null && end != null && !end.isBefore(start)) {
                durationMs = java.time.Duration.between(start, end).toMillis();
            }
        }
        return JobRunResponse.builder()
                .id(run.getId())
                .jobId(run.getJob() != null ? run.getJob().getId() : null)
                .occurrenceKey(run.getOccurrenceKey())
                .status(run.getStatus())
                .attemptCount(run.getAttemptCount())
                .maxAttempts(run.getMaxAttempts())
                .nextAttemptAt(run.getNextAttemptAt())
                .ownerWorkerId(run.getOwnerWorker() != null ? run.getOwnerWorker().getId() : null)
                .fencing(run.getFencing())
                .cancelRequested(run.getCancelRequested())
                .failureReason(failureReason)
                .durationMs(durationMs)
                .createdAt(run.getCreatedAt())
                .updatedAt(run.getUpdatedAt())
                .build();
    }

    private JobAttemptResponse toAttemptResponse(JobAttempt attempt) {
        return JobAttemptResponse.builder()
                .id(attempt.getId())
                .runId(attempt.getRun() != null ? attempt.getRun().getId() : null)
                .attemptNumber(attempt.getAttemptNumber())
                .workerId(attempt.getWorker() != null ? attempt.getWorker().getId() : null)
                .status(attempt.getStatus())
                .output(attempt.getOutput())
                .error(attempt.getError())
                .startedAt(attempt.getStartedAt())
                .endedAt(attempt.getEndedAt())
                .build();
    }

    public record Canceled(JobRun run, boolean sideEffectMayContinue) {}

    public record Triggered(JobRun run, boolean created) {}
}
