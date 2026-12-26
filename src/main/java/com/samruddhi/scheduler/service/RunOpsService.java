package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.FailureCategoryCount;
import com.samruddhi.scheduler.dto.FailureSummaryResponse;
import com.samruddhi.scheduler.dto.JobAttemptResponse;
import com.samruddhi.scheduler.dto.JobAttemptSummary;
import com.samruddhi.scheduler.dto.JobRunResponse;
import com.samruddhi.scheduler.dto.PaginatedResponse;
import com.samruddhi.scheduler.entity.AttemptStatus;
import com.samruddhi.scheduler.entity.FailureCategory;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobAttempt;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.PublicStatus;
import com.samruddhi.scheduler.entity.RetryDecision;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.exception.ConflictException;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.metrics.SchedulerMetrics;
import com.samruddhi.scheduler.repository.JobAttemptRepository;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.scheduler.OccurrenceKeyGenerator;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Manual run operations on the durable model. Retrying requeues the SAME run
 * (same identity, new attempt); rerunning is a fresh manual trigger (new
 * identity) via {@link #triggerManual}.
 */
@Service
public class RunOpsService {

    static final int MAX_PAGE_SIZE = 100;
    static final int MAX_IDEMPOTENCY_KEY_LENGTH = 128;
    static final int MAX_RETRY_REASON_LENGTH = 300;
    private     static final Set<String> RUN_SORT_FIELDS = Set.of(
            "createdAt", "updatedAt", "nextAttemptAt", "deadLetteredAt",
            "exhaustedAt", "attemptCount", "status", "id",
            "startedAt", "completedAt", "durationMs");

    private final JobRepository jobRepository;
    private final JobRunRepository runRepository;
    private final JobAttemptRepository attemptRepository;
    private final OccurrenceKeyGenerator keys;
    private final AuditService audit;
    private final FailureClassifier failureClassifier;
    private final SchedulerMetrics metrics;
    private final JdbcTemplate jdbcTemplate;

    @org.springframework.beans.factory.annotation.Autowired
    public RunOpsService(JobRepository jobRepository, JobRunRepository runRepository,
                         JobAttemptRepository attemptRepository, OccurrenceKeyGenerator keys,
                         AuditService audit, FailureClassifier failureClassifier,
                         SchedulerMetrics metrics, JdbcTemplate jdbcTemplate) {
        this.jobRepository = jobRepository;
        this.runRepository = runRepository;
        this.attemptRepository = attemptRepository;
        this.keys = keys;
        this.audit = audit;
        this.failureClassifier = failureClassifier;
        this.metrics = metrics;
        this.jdbcTemplate = jdbcTemplate;
    }

/**
 * Manually triggers a run outside the cron schedule. Idempotent under a
 * client-supplied key: repeats return the existing run instead of creating
 * a duplicate (2026-PLAN §6).
 *
 * <p>Transactional as a whole: the idempotency race is handled by
 * {@code ON CONFLICT DO NOTHING RETURNING id} at the database level, and
 * the audit entry is persisted in the same transaction as the mutation.
 * If the mutation rolls back, no audit row survives; if the audit row
 * cannot be persisted, the mutation fails too.
 */
    @Transactional
    public Triggered triggerManual(Long jobId, String payloadOverride, String idempotencyKey, String actor) {
        return triggerManualInOperation(jobId, payloadOverride, idempotencyKey, actor);
    }

    private Triggered triggerManualInOperation(Long jobId, String payloadOverride,
                                               String idempotencyKey, String actor) {
        Job job = jobRepository.findById(jobId)
                .orElseThrow(() -> new ResourceNotFoundException("Job not found with id " + jobId));
        String key = normalizeIdempotencyKey(idempotencyKey);
        if (key != null) {
            Optional<JobRun> existing = runRepository.findByIdempotencyKey(key);
            if (existing.isPresent()) {
                assertIdempotentMatch(existing.get(), jobId, payloadOverride);
                audit.audit(actor, "run.trigger", "run", existing.get().getId(),
                        "jobId=" + jobId);
                return new Triggered(existing.get(), false);
            }
        }
        if (job.getStatus() != JobStatus.ACTIVE) {
            throw new IllegalArgumentException("Job " + jobId + " is not ACTIVE (status=" + job.getStatus() + ")");
        }
        int maxAttempts = (job.getMaxRetries() == null ? 0 : Math.max(0, job.getMaxRetries())) + 1;
        if (key != null) {
            String occurrenceKey = "manual:" + key;
            try {
                Long runId = jdbcTemplate.queryForObject("""
                        INSERT INTO job_run
                            (job_id, occurrence_key, status, attempt_count, max_attempts,
                             next_attempt_at, idempotency_key, run_payload, fencing,
                             cancel_requested, created_at, updated_at)
                        VALUES (?, ?, ?, 0, ?, ?, ?, ?, 0, false, ?, ?)
                        ON CONFLICT (job_id, occurrence_key) DO NOTHING
                        RETURNING id
                        """, Long.class,
                        job.getId(), occurrenceKey, RunStatus.QUEUED.name(), maxAttempts,
                        LocalDateTime.now(), key, payloadOverride, LocalDateTime.now(),
                        LocalDateTime.now());
                JobRun saved = runRepository.findById(runId)
                        .orElseThrow(() -> new IllegalStateException("Inserted run vanished: " + runId));
                audit.audit(actor, "run.trigger", "run", saved.getId(), "jobId=" + jobId);
                return new Triggered(saved, true);
            }             catch (EmptyResultDataAccessException | DuplicateKeyException e) {
                JobRun winner = runRepository.findByIdempotencyKey(key)
                        .orElseThrow(() -> e);
                assertIdempotentMatch(winner, jobId, payloadOverride);
                return new Triggered(winner, false);
            }
        }
        JobRun run = JobRun.builder()
                .job(job)
                .occurrenceKey(keys.manualKey())
                .status(RunStatus.QUEUED)
                .attemptCount(0)
                .maxAttempts(maxAttempts)
                .nextAttemptAt(LocalDateTime.now())
                .idempotencyKey(null)
                .runPayload(payloadOverride)
                .build();
        JobRun saved = runRepository.saveAndFlush(run);
        audit.audit(actor, "run.trigger", "run", saved.getId(), "jobId=" + jobId);
        return new Triggered(saved, true);
    }

    private static String normalizeIdempotencyKey(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String key = raw.strip();
        if (key.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new IllegalArgumentException(
                    "Idempotency-Key must be at most " + MAX_IDEMPOTENCY_KEY_LENGTH + " characters");
        }
        return key;
    }

    private static void assertIdempotentMatch(JobRun existing, Long jobId, String payloadOverride) {
        Long existingJobId = existing.getJob() != null ? existing.getJob().getId() : null;
        if (!java.util.Objects.equals(existingJobId, jobId)) {
            throw new ConflictException(
                    "Idempotency-Key was already used for a different job (run " + existing.getId() + ")");
        }
        if (!java.util.Objects.equals(existing.getRunPayload(), payloadOverride)) {
            throw new ConflictException(
                    "Idempotency-Key was already used with a different payload override (run "
                            + existing.getId() + ")");
        }
    }

    /**
     * Reruns a terminal job run as a brand-new manual run (new identity),
     * optionally carrying over the source run's payload override. Unlike
     * {@link #retryRun}, this never touches the source run's state or history.
     * Live runs must not be replayed concurrently.
     */
    @Transactional
    public Triggered rerun(Long sourceRunId, String idempotencyKey, String actor) {
        return rerunInOperation(sourceRunId, idempotencyKey, actor);
    }

    private Triggered rerunInOperation(Long sourceRunId, String idempotencyKey, String actor) {
        JobRun source = runRepository.findById(sourceRunId)
                .orElseThrow(() -> new ResourceNotFoundException("Run not found with id " + sourceRunId));
        if (!isTerminal(source.getStatus())) {
            throw new IllegalStateException("Run " + sourceRunId + " is " + source.getStatus()
                    + "; only terminal runs can be rerun");
        }
        Long jobId = source.getJob() != null ? source.getJob().getId() : null;
        if (jobId == null) {
            throw new IllegalStateException("Source run " + sourceRunId + " has no job; cannot rerun");
        }
        Triggered triggered = triggerManualInOperation(
                jobId, source.getRunPayload(), idempotencyKey, actor);
        metrics.manualRerun();
        audit.audit(actor, "run.rerun", "run", sourceRunId,
                "newRunId=" + triggered.run().getId());
        return triggered;
    }

    private static boolean isTerminal(RunStatus status) {
        return status == RunStatus.SUCCEEDED || status == RunStatus.FAILED
                || status == RunStatus.EXHAUSTED || status == RunStatus.CANCELLED;
    }

    /** Requeues an eligible terminal run for another attempt (same identity). */
    @Transactional
    public JobRun retryRun(Long runId, String actor) {
        return retryRun(runId, actor, false, false, null);
    }

    /**
     * Manual retry with optional ADMIN-only override of an exhausted budget.
     * Overriding extends {@code maxAttempts} by one instead of deleting or
     * reusing attempt rows, so history remains append-only. The optional reason
     * is sanitized and audited.
     */
    @Transactional
    public JobRun retryRun(Long runId, String actor, boolean admin,
                           boolean overrideExhausted, String reason) {
        if (overrideExhausted && !admin) {
            throw new AccessDeniedException("Only ADMIN may override an exhausted retry budget");
        }
        JobRun run = runRepository.findByIdForUpdate(runId)
                .orElseThrow(() -> new ResourceNotFoundException("Run not found with id " + runId));
        if (run.getStatus() != RunStatus.FAILED && run.getStatus() != RunStatus.EXHAUSTED
                && run.getStatus() != RunStatus.CANCELLED) {
            throw new IllegalStateException("Run " + runId + " is " + run.getStatus()
                    + "; only FAILED/EXHAUSTED/CANCELLED runs can be retried");
        }
        if (run.getStatus() == RunStatus.EXHAUSTED && !overrideExhausted) {
            throw new IllegalStateException("Run " + runId
                    + " is EXHAUSTED; only ADMIN may retry with overrideExhausted=true");
        }
        int attempts = run.getAttemptCount() == null ? 0 : run.getAttemptCount();
        int maxAttempts = run.getMaxAttempts() == null ? 0 : run.getMaxAttempts();
        boolean extended = false;
        if (attempts >= maxAttempts) {
            if (!overrideExhausted) {
                throw new IllegalStateException("Run " + runId + " exhausted its attempts ("
                        + attempts + "/" + maxAttempts + ")");
            }
            run.setMaxAttempts(attempts + 1);
            extended = true;
        }
        run.setStatus(RunStatus.QUEUED);
        run.setNextAttemptAt(LocalDateTime.now());
        run.setLeaseToken(null);
        run.setOwnerWorker(null);
        run.setLeaseExpiresAt(null);
        run.setCancelRequested(false);
        run.setExhaustedAt(null);
        run.setFailureCategory(null);
        run.setDeadLetteredAt(null);
        run.setDeadLetterReason(null);
        JobRun saved = runRepository.save(run);
        String safeReason = sanitizeReason(reason);
        metrics.manualRetry(extended);
        StringBuilder detail = new StringBuilder("attempts=").append(attempts)
                .append('/').append(extended ? attempts + 1 : maxAttempts);
        if (overrideExhausted) {
            detail.append("; overrideExhausted=true; extended=").append(extended);
        }
        if (safeReason != null) {
            detail.append("; reason=").append(safeReason);
        }
        audit.audit(actor, "run.retry", "run", runId, detail.toString());
        return saved;
    }

    private String sanitizeReason(String reason) {
        String safe = failureClassifier.sanitizeError(reason);
        return safe == null ? null : failureClassifier.truncate(safe, MAX_RETRY_REASON_LENGTH);
    }

    /**
     * Cancels a run. QUEUED stops durably. RUNNING only requests cancellation:
     * renewals are revoked and the worker/reconciler converge it to CANCELLED,
     * but an in-flight external side effect may still complete.
     */
    @Transactional
    public Canceled cancelRun(Long runId, String actor) {
        // Row-locked: serializes with claim/ack/reconciler so a cancel racing a
        // claim cannot read QUEUED before the claim commits and then overwrite
        // RUNNING after it, falsely reporting no side effects.
        JobRun run = runRepository.findByIdForUpdate(runId)
                .orElseThrow(() -> new ResourceNotFoundException("Run not found with id " + runId));
        if (run.getStatus() == RunStatus.SUCCEEDED || run.getStatus() == RunStatus.FAILED
                || run.getStatus() == RunStatus.EXHAUSTED || run.getStatus() == RunStatus.CANCELLED) {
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
            run.setLeaseToken(null);
            run.setOwnerWorker(null);
            run.setLeaseExpiresAt(null);
        }
        JobRun saved = runRepository.save(run);
        audit.audit(actor, "run.cancel", "run", runId, "from=" + from);
        return new Canceled(saved, mayContinue);
    }

    @Transactional(readOnly = true)
    public JobRun getRun(Long runId) {
        return runRepository.findRunWithJob(runId)
                .orElseThrow(() -> new ResourceNotFoundException("Run not found with id " + runId));
    }

    @Transactional(readOnly = true)
    public PaginatedResponse<JobRunResponse> searchRuns(RunStatus status, PublicStatus publicStatus,
                                                        Long jobId, Long workerId,
                                                        LocalDateTime from, LocalDateTime to,
                                                        int page, int size) {
        return searchRuns(status, publicStatus, jobId, workerId, from, to,
                null, null, null, null, null, page, size);
    }

    /**
     * Filtered run listing. Failure/dead-letter filters, free-text search over
     * occurrence key and job name, and allow-listed sorting are optional.
     */
    @Transactional(readOnly = true)
    public PaginatedResponse<JobRunResponse> searchRuns(RunStatus status, PublicStatus publicStatus,
                                                        Long jobId, Long workerId,
                                                        LocalDateTime from, LocalDateTime to,
                                                        FailureCategory failureCategory,
                                                        Boolean deadLettered, String search,
                                                        String sort, String direction,
                                                        int page, int size) {
        if (page < 0) throw new IllegalArgumentException("page must be >= 0");
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be 1.." + MAX_PAGE_SIZE);
        }
        Sort sortSpec = runSort(sort, direction);
        String searchPattern = searchPattern(search);
        // Specifications, not `(:x is null or …)` JPQL: PostgreSQL cannot infer
        // the bind type of a null enum parameter (SQLState 42P18), so optional
        // filters are added as predicates only when present — never bound null.
        org.springframework.data.jpa.domain.Specification<JobRun> spec = (root, query, cb) -> {
            var predicates = new java.util.ArrayList<jakarta.persistence.criteria.Predicate>();
            if (status != null) predicates.add(cb.equal(root.get("status"), status));
            if (publicStatus != null) {
                var runStatus = root.get("status");
                var attempts = root.get("attemptCount").as(Integer.class);
                switch (publicStatus) {
                    case PENDING -> predicates.add(cb.and(cb.equal(runStatus, RunStatus.QUEUED),
                            cb.or(cb.isNull(attempts), cb.equal(attempts, 0))));
                    case RETRYING -> predicates.add(cb.and(cb.equal(runStatus, RunStatus.QUEUED),
                            cb.greaterThan(attempts, 0)));
                    case RUNNING -> predicates.add(cb.equal(runStatus, RunStatus.RUNNING));
                    case COMPLETED -> predicates.add(cb.equal(runStatus, RunStatus.SUCCEEDED));
                    case FAILED -> predicates.add(runStatus.in(List.of(RunStatus.FAILED, RunStatus.EXHAUSTED)));
                    case CANCELLED -> predicates.add(cb.equal(runStatus, RunStatus.CANCELLED));
                }
            }
            if (jobId != null) predicates.add(cb.equal(root.get("job").get("id"), jobId));
            if (workerId != null) predicates.add(cb.equal(root.get("ownerWorker").get("id"), workerId));
            if (from != null) predicates.add(
                    cb.greaterThanOrEqualTo(root.get("createdAt").as(LocalDateTime.class), from));
            if (to != null) predicates.add(
                    cb.lessThanOrEqualTo(root.get("createdAt").as(LocalDateTime.class), to));
            if (failureCategory != null) {
                predicates.add(cb.equal(root.get("failureCategory"), failureCategory));
            }
            if (deadLettered != null) {
                predicates.add(deadLettered
                        ? cb.isNotNull(root.get("deadLetteredAt"))
                        : cb.isNull(root.get("deadLetteredAt")));
            }
            if (searchPattern != null) {
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("occurrenceKey")), searchPattern, '\\'),
                        cb.like(cb.lower(root.get("job").get("name")), searchPattern, '\\')));
            }
            return cb.and(predicates.toArray(new jakarta.persistence.criteria.Predicate[0]));
        };
        Page<JobRun> result = runRepository.findAll(spec, PageRequest.of(page, size, sortSpec));
        List<JobRunResponse> items = result.getContent().stream().map(this::toResponse).toList();
        return PaginatedResponse.<JobRunResponse>builder()
                .items(items).page(page).size(size)
                .totalElements(result.getTotalElements()).totalPages(result.getTotalPages())
                .build();
    }

    /**
     * Extended run listing that adds optional job‑name, trigger‑type and retry‑state
     * filtering, date‑range validation and batch attempt loading.
     *
     * @param status run status filter (null = any)
     * @param publicStatus public‑status filter (null = any)
     * @param jobId job identifier (null = any)
     * @param workerId worker identifier (null = any)
     * @param from lower UTC bound (inclusive) for createdAt; may be null
     * @param to upper UTC bound (exclusive) for createdAt; may be null
     * @param jobName case‑insensitive partial match against job name (null = any)
     * @param triggerType one of MANUAL / SCHEDULED (null = any)
     * @param retryState one of NEVER_RETRIED / RETRIED / RETRYING / EXHAUSTED (null = any)
     * @param sort sort field name
     * @param direction sort direction ("asc" or "desc")
     * @param page zero‑based page number (default 0)
     * @param size page size 1..MAX_PAGE_SIZE (default 20)
     * @return paginated response of JobRunResponse
     */
    @Transactional(readOnly = true)
    public PaginatedResponse<JobRunResponse> searchRunsExtended(
            RunStatus status, PublicStatus publicStatus,
            Long jobId, Long workerId,
            LocalDateTime from, LocalDateTime to,
            String jobName,
            String triggerType,
            String retryState,
            String search,
            String sort, String direction,
            FailureCategory failureCategory,
            Boolean deadLettered,
            int page, int size) {
        if (page < 0) throw new IllegalArgumentException("page must be >= 0");
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be 1.." + MAX_PAGE_SIZE);
        }
        // Validate date range
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("from must be <= to");
        }
        Sort sortSpec = runSort(sort, direction);
        String searchPattern = searchPattern(search);
        // Specifications, not `(:x is null or …)` JPQL: PostgreSQL cannot infer
        // the bind type of a null enum parameter (SQLState 42P18), so optional
        // filters are added as predicates only when present — never bound null.
        org.springframework.data.jpa.domain.Specification<JobRun> spec = (root, query, cb) -> {
            var predicates = new java.util.ArrayList<jakarta.persistence.criteria.Predicate>();
            if (status != null) predicates.add(cb.equal(root.get("status"), status));
            if (publicStatus != null) {
                var runStatus = root.get("status");
                var attempts = root.get("attemptCount").as(Integer.class);
                switch (publicStatus) {
                    case PENDING -> predicates.add(cb.and(cb.equal(runStatus, RunStatus.QUEUED),
                            cb.or(cb.isNull(attempts), cb.equal(attempts, 0))));
                    case RETRYING -> predicates.add(cb.and(cb.equal(runStatus, RunStatus.QUEUED),
                            cb.greaterThan(attempts, 0)));
                    case RUNNING -> predicates.add(cb.equal(runStatus, RunStatus.RUNNING));
                    case COMPLETED -> predicates.add(cb.equal(runStatus, RunStatus.SUCCEEDED));
                    case FAILED -> predicates.add(runStatus.in(List.of(RunStatus.FAILED, RunStatus.EXHAUSTED)));
                    case CANCELLED -> predicates.add(cb.equal(runStatus, RunStatus.CANCELLED));
                }
            }
            if (jobId != null) predicates.add(cb.equal(root.get("job").get("id"), jobId));
            if (workerId != null) predicates.add(cb.equal(root.get("ownerWorker").get("id"), workerId));
            if (from != null) predicates.add(
                    cb.greaterThanOrEqualTo(root.get("createdAt").as(LocalDateTime.class), from));
            if (to != null) predicates.add(
                    cb.lessThanOrEqualTo(root.get("createdAt").as(LocalDateTime.class), to));
            // ---- job‑name filter (case‑insensitive partial match) ----
            if (jobName != null && !jobName.isBlank()) {
                String pat = "%" + jobName.toLowerCase(Locale.ROOT)
                        .replace("\\", "\\%")
                        .replace("%", "\\%")
                        .replace("_", "\\_") + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("job").get("name")), pat, '\\'),
                        cb.like(cb.lower(root.get("occurrenceKey")), pat, '\\')));
            }
            // ---- trigger‑type filter (MANUAL / SCHEDULED) ----
            if (triggerType != null) {
                String t = triggerType.toUpperCase(Locale.ROOT).replace('-', '_');
                if (t.equals("MANUAL")) {
                    predicates.add(cb.like(root.get("occurrenceKey"), "manual:%"));
                } else if (t.equals("SCHEDULED")) {
                    predicates.add(cb.notLike(root.get("occurrenceKey"), "manual:%"));
                }
            }
            // ---- retry‑state filter ----
            if (retryState != null) {
                String rs = retryState.toUpperCase(Locale.ROOT).replace('-', '_');
                switch (rs) {
                    case "NEVER_RETRIED" -> {
                        // No retry has occurred: attemptCount <= 1 and not (QUEUED with attempts>0)
                        predicates.add(cb.or(
                                cb.isNull(root.get("attemptCount")),
                                cb.le(root.get("attemptCount"), 1)));
                        predicates.add(cb.not(cb.and(
                                cb.equal(root.get("status"), RunStatus.QUEUED),
                                cb.gt(root.get("attemptCount"), 0))));
                    }
                    case "RETRIED" -> {
                        // At least two attempts have been made
                        predicates.add(cb.gt(root.get("attemptCount"), 1));
                    }
                    case "RETRYING" -> {
                        // Run is QUEUED and has at least one attempt already
                        predicates.add(cb.and(
                                cb.equal(root.get("status"), RunStatus.QUEUED),
                                cb.gt(root.get("attemptCount"), 0)));
                    }
                    case "EXHAUSTED" -> {
                        predicates.add(cb.equal(root.get("status"), RunStatus.EXHAUSTED));
                    }
                    default -> {} // unsupported value → no predicate (will be rejected by controller)
                }
            }
            if (failureCategory != null) {
                predicates.add(cb.equal(root.get("failureCategory"), failureCategory));
            }
            if (deadLettered != null) {
                predicates.add(deadLettered
                        ? cb.isNotNull(root.get("deadLetteredAt"))
                        : cb.isNull(root.get("deadLetteredAt")));
            }
            if (searchPattern != null) {
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("occurrenceKey")), searchPattern, '\\'),
                        cb.like(cb.lower(root.get("job").get("name")), searchPattern, '\\')));
            }
            return cb.and(predicates.toArray(new jakarta.persistence.criteria.Predicate[0]));
        };
        Page<JobRun> result = runRepository.findAll(spec, PageRequest.of(page, size, sortSpec));
        // ---- Batch‑load attempts and map responses (avoids N+1) ----
        List<Long> runIds = result.getContent().stream()
                .map(JobRun::getId).collect(java.util.stream.Collectors.toList());
        List<JobAttempt> attempts;
        if (!runIds.isEmpty()) {
            attempts = attemptRepository.findByRunIdInOrderByRunIdAscAttemptNumberAsc(runIds);
        } else {
            attempts = List.of();
        }
        // Group attempts by run ID for O(1) lookup
        Map<Long, List<JobAttempt>> attemptsByRun = attempts.stream()
                .collect(java.util.stream.Collectors.groupingBy(a -> a.getRun().getId()));
        // Use the batch‑aware toResponse overload
        List<JobRunResponse> items = result.getContent().stream()
                .map(run -> toResponse(run, attemptsByRun.getOrDefault(run.getId(), List.of())))
                .collect(java.util.stream.Collectors.toList());
        return PaginatedResponse.<JobRunResponse>builder()
                .items(items).page(page).size(size)
                .totalElements(result.getTotalElements()).totalPages(result.getTotalPages())
                .build();
    }

    /** Dead-letter listing: terminal runs annotated with dead-letter metadata. */
    @Transactional(readOnly = true)
    public PaginatedResponse<JobRunResponse> listDeadLetters(FailureCategory failureCategory, Long jobId,
                                                             int page, int size) {
        return searchRuns(null, null, jobId, null, null, null, failureCategory,
                true, null, "deadLetteredAt", "desc", page, size);
    }

    private static Sort runSort(String sort, String direction) {
        String field = sort == null || sort.isBlank() ? "createdAt" : sort.strip();
        if (!RUN_SORT_FIELDS.contains(field)) {
            throw new IllegalArgumentException("Unsupported sort field: " + sort);
        }
        Sort.Direction dir;
        if (direction == null || direction.isBlank()) {
            dir = Sort.Direction.DESC;
        } else {
            dir = Sort.Direction.fromOptionalString(direction.strip()).orElseThrow(() ->
                    new IllegalArgumentException("direction must be asc or desc"));
        }
        Sort.Order primary = new Sort.Order(dir, field);
        if (field.equals("nextAttemptAt") || field.equals("deadLetteredAt") || field.equals("exhaustedAt")
                || field.equals("startedAt") || field.equals("completedAt") || field.equals("durationMs")) {
            primary = primary.nullsLast();
        }
        if (field.equals("id")) {
            return Sort.by(primary);
        }
        return Sort.by(primary, new Sort.Order(dir, "id"));
    }

    private static String searchPattern(String search) {
        if (search == null || search.isBlank()) return null;
        String trimmed = search.strip();
        if (trimmed.length() > 200) trimmed = trimmed.substring(0, 200);
        String escaped = trimmed.toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return "%" + escaped + "%";
    }

    @Transactional(readOnly = true)
    public PaginatedResponse<JobAttemptSummary> searchAttempts(AttemptStatus status, Long jobId, Long workerId,
                                                               LocalDateTime from, LocalDateTime to,
                                                               int page, int size) {
        return searchAttempts(status, jobId, workerId, from, to, null, null, page, size);
    }

    @Transactional(readOnly = true)
    public PaginatedResponse<JobAttemptSummary> searchAttempts(AttemptStatus status, Long jobId, Long workerId,
                                                               LocalDateTime from, LocalDateTime to,
                                                               FailureCategory failureCategory,
                                                               Boolean leaseExpired,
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
            if (failureCategory != null) {
                predicates.add(cb.equal(root.get("failureCategory"), failureCategory));
            }
            if (leaseExpired != null) {
                predicates.add(leaseExpired ? cb.isTrue(root.get("leaseExpired"))
                        : cb.isFalse(root.get("leaseExpired")));
            }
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
                    .failureCategory(a.getFailureCategory())
                    .retryDecision(a.getRetryDecision())
                    .leaseExpired(Boolean.TRUE.equals(a.getLeaseExpired()))
                    .errorCode(a.getErrorCode())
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

    /** Bounded operational failure overview derived from durable diagnostics. */
    @Transactional(readOnly = true)
    public FailureSummaryResponse failureSummary() {
        long failedAttempts = attemptRepository.countByStatus(AttemptStatus.FAILED);
        long timedOutAttempts = attemptRepository.countByStatus(AttemptStatus.TIMED_OUT);
        return FailureSummaryResponse.builder()
                .totalAttemptFailures(failedAttempts + timedOutAttempts)
                .retriesScheduled(attemptRepository.countByRetryDecision(RetryDecision.RETRY))
                .noRetryFailures(attemptRepository.countByRetryDecision(RetryDecision.NO_RETRY))
                .exhaustedFailures(attemptRepository.countByRetryDecision(RetryDecision.EXHAUSTED))
                .leaseExpiredAttempts(attemptRepository.countByLeaseExpiredTrue())
                .deadLetteredRuns(runRepository.countByDeadLetteredAtIsNotNull())
                .failedRuns(runRepository.countByStatus(RunStatus.FAILED))
                .exhaustedRuns(runRepository.countByStatus(RunStatus.EXHAUSTED))
                .retryingRuns(runRepository.countByStatusAndAttemptCountGreaterThan(RunStatus.QUEUED, 0))
                .failuresByCategory(toCategoryCounts(attemptRepository.countGroupedByFailureCategory()))
                .deadLettersByCategory(toCategoryCounts(runRepository.countDeadLettersByFailureCategory()))
                .generatedAt(LocalDateTime.now())
                .build();
    }

    private static List<FailureCategoryCount> toCategoryCounts(List<Object[]> rows) {
        Map<FailureCategory, Long> counts = new EnumMap<>(FailureCategory.class);
        if (rows != null) {
            for (Object[] row : rows) {
                FailureCategory category = row[0] == null
                        ? FailureCategory.UNKNOWN : (FailureCategory) row[0];
                long count = row[1] == null ? 0L : ((Number) row[1]).longValue();
                counts.merge(category, count, Long::sum);
            }
        }
        List<FailureCategoryCount> result = new ArrayList<>(counts.size());
        counts.entrySet().stream()
                .sorted((a, b) -> {
                    int byCount = Long.compare(b.getValue(), a.getValue());
                    return byCount != 0 ? byCount : a.getKey().name().compareTo(b.getKey().name());
                })
                .forEach(entry -> result.add(FailureCategoryCount.builder()
                        .category(entry.getKey()).count(entry.getValue()).build()));
        return result;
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
                .map(JobAttempt::getError)
                .map(failureClassifier::sanitizeError)
                .orElse(null);
        Long durationMs = null;
        if (!attempts.isEmpty()) {
            LocalDateTime start = attempts.get(0).getStartedAt();
            LocalDateTime end = attempts.get(attempts.size() - 1).getEndedAt();
            if (start != null && end != null && !end.isBefore(start)) {
                durationMs = java.time.Duration.between(start, end).toMillis();
            }
        }
        LocalDateTime startedAt = attempts.stream()
                .map(JobAttempt::getStartedAt)
                .filter(java.util.Objects::nonNull)
                .findFirst().orElse(null);
        LocalDateTime endedAt = null;
        for (int i = attempts.size() - 1; i >= 0; i--) {
            if (attempts.get(i).getEndedAt() != null) {
                endedAt = attempts.get(i).getEndedAt();
                break;
            }
        }
        LocalDateTime leaseExpiresAt = run.getLeaseExpiresAt();
        boolean leaseExpired = run.getStatus() == RunStatus.RUNNING
                && leaseExpiresAt != null
                && leaseExpiresAt.isBefore(LocalDateTime.now());
        return JobRunResponse.builder()
                .id(run.getId())
                .jobId(run.getJob() != null ? run.getJob().getId() : null)
                .jobName(run.getJob() != null ? run.getJob().getName() : null)
                .jobStatus(run.getJob() != null ? run.getJob().getStatus() : null)
                .jobPriority(run.getJob() != null ? run.getJob().getPriority() : null)
                .occurrenceKey(run.getOccurrenceKey())
                .status(run.getStatus())
                .publicStatus(StatusMapper.toPublic(run.getStatus(), run.getAttemptCount()))
                .attemptCount(run.getAttemptCount())
                .maxAttempts(run.getMaxAttempts())
                .nextAttemptAt(run.getNextAttemptAt())
                .ownerWorkerId(run.getOwnerWorker() != null ? run.getOwnerWorker().getId() : null)
                .ownerWorkerName(run.getOwnerWorker() != null ? run.getOwnerWorker().getWorkerName() : null)
                .leaseExpiresAt(leaseExpiresAt)
                .leaseExpired(leaseExpired)
                .fencing(run.getFencing())
                .cancelRequested(run.getCancelRequested())
                .failureReason(failureReason)
                .failureCategory(run.getFailureCategory())
                .deadLettered(run.getDeadLetteredAt() != null)
                .deadLetteredAt(run.getDeadLetteredAt())
                .deadLetterReason(failureClassifier.sanitizeError(run.getDeadLetterReason()))
                .durationMs(durationMs)
                .startedAt(startedAt)
                .endedAt(endedAt)
                .createdAt(run.getCreatedAt())
                .updatedAt(run.getUpdatedAt())
                .build();
    }

    /**
     * Batch-aware response builder: populates {@code durationMs}, {@code startedAt},
     * {@code completedAt} from the given attempts (single repository query).
     */
    @Transactional(readOnly = true)
    public JobRunResponse toResponse(JobRun run, List<JobAttempt> attempts) {
        String failureReason = attempts.stream()
                .reduce((first, second) -> second)
                .map(JobAttempt::getError)
                .map(failureClassifier::sanitizeError)
                .orElse(null);
        Long durationMs = null;
        if (!attempts.isEmpty()) {
            LocalDateTime start = attempts.get(0).getStartedAt();
            LocalDateTime end = attempts.get(attempts.size() - 1).getEndedAt();
            if (start != null && end != null && !end.isBefore(start)) {
                durationMs = java.time.Duration.between(start, end).toMillis();
            }
        }
        LocalDateTime startedAt = attempts.stream()
                .map(JobAttempt::getStartedAt)
                .filter(java.util.Objects::nonNull)
                .findFirst().orElse(null);
        LocalDateTime endedAt = null;
        for (int i = attempts.size() - 1; i >= 0; i--) {
            if (attempts.get(i).getEndedAt() != null) {
                endedAt = attempts.get(i).getEndedAt();
                break;
            }
        }
        LocalDateTime leaseExpiresAt = run.getLeaseExpiresAt();
        boolean leaseExpired = run.getStatus() == RunStatus.RUNNING
                && leaseExpiresAt != null
                && leaseExpiresAt.isBefore(LocalDateTime.now());
        return JobRunResponse.builder()
                .id(run.getId())
                .jobId(run.getJob() != null ? run.getJob().getId() : null)
                .jobName(run.getJob() != null ? run.getJob().getName() : null)
                .jobStatus(run.getJob() != null ? run.getJob().getStatus() : null)
                .jobPriority(run.getJob() != null ? run.getJob().getPriority() : null)
                .occurrenceKey(run.getOccurrenceKey())
                .status(run.getStatus())
                .publicStatus(StatusMapper.toPublic(run.getStatus(), run.getAttemptCount()))
                .attemptCount(run.getAttemptCount())
                .maxAttempts(run.getMaxAttempts())
                .nextAttemptAt(run.getNextAttemptAt())
                .ownerWorkerId(run.getOwnerWorker() != null ? run.getOwnerWorker().getId() : null)
                .ownerWorkerName(run.getOwnerWorker() != null ? run.getOwnerWorker().getWorkerName() : null)
                .leaseExpiresAt(leaseExpiresAt)
                .leaseExpired(leaseExpired)
                .fencing(run.getFencing())
                .cancelRequested(run.getCancelRequested())
                .failureReason(failureReason)
                .failureCategory(run.getFailureCategory())
                .deadLettered(run.getDeadLetteredAt() != null)
                .deadLetteredAt(run.getDeadLetteredAt())
                .deadLetterReason(failureClassifier.sanitizeError(run.getDeadLetterReason()))
                .durationMs(durationMs)
                .startedAt(startedAt)
                .endedAt(endedAt)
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
                .error(failureClassifier.sanitizeError(attempt.getError()))
                .failureCategory(attempt.getFailureCategory())
                .retryDecision(attempt.getRetryDecision())
                .retryDelaySeconds(attempt.getRetryDelaySeconds())
                .nextRetryAt(attempt.getNextRetryAt())
                .leaseExpired(Boolean.TRUE.equals(attempt.getLeaseExpired()))
                .errorCode(attempt.getErrorCode())
                .startedAt(attempt.getStartedAt())
                .endedAt(attempt.getEndedAt())
                .build();
    }

    public record Canceled(JobRun run, boolean sideEffectMayContinue) {}

    public record Triggered(JobRun run, boolean created) {}
}
