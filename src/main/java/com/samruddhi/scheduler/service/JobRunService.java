package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.*;
import com.samruddhi.scheduler.metrics.SchedulerMetrics;
import com.samruddhi.scheduler.repository.JobAttemptRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.samruddhi.scheduler.service.AuditService;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class JobRunService {

    private static final Logger log = LoggerFactory.getLogger(JobRunService.class);

    private final JobRunRepository runRepository;
    private final JobAttemptRepository attemptRepository;
    private final RetryPolicy retryPolicy;
    private final SchedulerMetrics metrics;
    private final FailureClassifier failureClassifier;
    private final AuditService audit;

    @org.springframework.beans.factory.annotation.Autowired
    public JobRunService(JobRunRepository runRepository,
                         JobAttemptRepository attemptRepository,
                         RetryPolicy retryPolicy, SchedulerMetrics metrics,
                         FailureClassifier failureClassifier,
                         AuditService audit) {
        this.runRepository = runRepository;
        this.attemptRepository = attemptRepository;
        this.retryPolicy = retryPolicy;
        this.metrics = metrics;
        this.failureClassifier = failureClassifier;
        this.audit = audit;
    }

    /**
     * Creates the logical run for an occurrence (I1). Exactly-once per
     * (job_id, occurrence_key): concurrent creators race on the UNIQUE
     * constraint; losers get the existing row.
     *
     * <p>Deliberately NOT transactional as a whole: each repository call runs
     * in its own transaction, so a lost UNIQUE race rolls back only the failed
     * INSERT and the fallback read runs fresh. Wrapping this in an outer
     * transaction would poison that transaction on a constraint violation.
     * Callers with an ambient transaction must therefore tolerate
     * {@link DataIntegrityViolationException} (skip the tick; the next tick
     * finds the winner's row via the pre-check).
     */
    public JobRun getOrCreateRun(Job job, String occurrenceKey, int maxAttempts) {
        Optional<JobRun> existing = runRepository.findByJobIdAndOccurrenceKey(job.getId(), occurrenceKey);
        if (existing.isPresent()) return existing.get();
        try {
            JobRun run = JobRun.builder()
                    .job(job)
                    .occurrenceKey(occurrenceKey)
                    .status(RunStatus.QUEUED)
                    .attemptCount(0)
                    .maxAttempts(maxAttempts)
                    .nextAttemptAt(LocalDateTime.now())
                    .build();
            JobRun created = runRepository.saveAndFlush(run);
            log.info("Run created: {} for job {} occurrence {}", created.getId(), job.getId(), occurrenceKey);
            return created;
        } catch (DataIntegrityViolationException e) {
            log.debug("Run already exists for job {} occurrence {}", job.getId(), occurrenceKey);
            return runRepository.findByJobIdAndOccurrenceKey(job.getId(), occurrenceKey)
                    .orElseThrow(() -> e);
        }
    }

    /**
     * Records a terminal attempt row (append-only) and advances the run.
     * Fencing is validated BEFORE any insert (correction 2 / C.2): stale owners
     * insert nothing, so the append-only log stays trustworthy and
     * UNIQUE(run, attempt) can never wedge legitimate retries.
     */
    @Transactional
    public void recordAttemptResult(Long runId, Worker worker, UUID leaseToken, long expectedFencing,
                                    int attemptNumber, boolean success, String output, String error) {
        log.info("Recording attempt result for run {} (success={}, attemptNumber={})", runId, success, attemptNumber);
        JobRun fresh = runRepository.findByIdForUpdate(runId)
                .orElseThrow(() -> new IllegalStateException("Run vanished: " + runId));
        if (fresh.getLeaseToken() == null || !fresh.getLeaseToken().equals(leaseToken)
                || fresh.getFencing() == null || fresh.getFencing() != expectedFencing) {
            log.warn("Stale lease ack rejected for run {} (fencing/token mismatch, nothing recorded)", runId);
            metrics.staleAckRejected();
            return;
        }
        if (fresh.getStatus() != RunStatus.RUNNING) {
            log.warn("Ack rejected for run {} (status={}, not RUNNING)", runId, fresh.getStatus());
            metrics.staleAckRejected();
            return;
        }
        if (attemptRepository.findByRunIdAndAttemptNumber(runId, attemptNumber).isPresent()) {
            log.warn("Duplicate ack for run {} attempt {} ignored (idempotent)", runId, attemptNumber);
            metrics.staleAckRejected();
            return;
        }
        int attemptsMade = Math.max(
                fresh.getAttemptCount() == null ? 0 : fresh.getAttemptCount(), attemptNumber);
        int maxAttempts = fresh.getMaxAttempts() == null ? 0 : fresh.getMaxAttempts();
        boolean cancelRequested = Boolean.TRUE.equals(fresh.getCancelRequested());
        FailureClassification classification = success ? null : failureClassifier.classify(error);
        RetryDecision decision = null;
        Long retryDelaySeconds = null;
        LocalDateTime nextRetryAt = null;
        if (!success) {
            if (cancelRequested) {
                decision = RetryDecision.CANCELLED;
            } else if (!classification.retryable()) {
                decision = RetryDecision.NO_RETRY;
            } else if (attemptsMade >= maxAttempts) {
                decision = RetryDecision.EXHAUSTED;
            } else {
                decision = RetryDecision.RETRY;
                // zero-based retry index = attemptsMade (attempt 1 done -> n=0 for next delay).
                // The job's own retryDelaySeconds is the base; the global cap still applies.
                Integer configured = fresh.getJob() != null ? fresh.getJob().getRetryDelaySeconds() : null;
                long base = configured == null || configured < 1
                        ? retryPolicy.getBaseDelaySeconds() : configured;
                RetryPolicy.Schedule schedule = retryPolicy.schedule(attemptsMade, base);
                retryDelaySeconds = schedule.delaySeconds();
                nextRetryAt = schedule.nextAttemptAt();
            }
        }
        JobAttempt attempt = JobAttempt.builder()
                .run(fresh)
                .attemptNumber(attemptNumber)
                .worker(worker)
                .leaseToken(leaseToken)
                .status(success ? AttemptStatus.SUCCEEDED : AttemptStatus.FAILED)
                .output(truncate(output))
                .error(classification == null ? null : classification.sanitizedMessage())
                .failureCategory(classification == null ? null : classification.category())
                .retryDecision(decision)
                .retryDelaySeconds(retryDelaySeconds)
                .nextRetryAt(nextRetryAt)
                .leaseExpired(false)
                .errorCode(classification == null ? null : classification.errorCode())
                .endedAt(LocalDateTime.now())
                .build();
        try {
            attemptRepository.saveAndFlush(attempt);
        } catch (DataIntegrityViolationException e) {
            // Lost a duplicate-delivery race: another thread already recorded
            // this (run, attempt). Idempotent no-op, never a 500.
            log.warn("Duplicate attempt row for run {} attempt {} ignored (idempotent)", runId, attemptNumber);
            metrics.staleAckRejected();
            return;
        }
        if (success) {
            metrics.attemptSucceeded();
            if (attemptNumber > 1 && !cancelRequested) metrics.retrySucceeded();
        } else {
            metrics.attemptFailed();
            metrics.failureClassified(classification.category());
        }

        // Cooperative cancel wins over the ack: the attempt is recorded for
        // history, but the run converges to CANCELLED, never SUCCEEDED.
        if (cancelRequested) {
            fresh.setStatus(RunStatus.CANCELLED);
            fresh.setNextAttemptAt(null);
            fresh.setLeaseToken(null);
            fresh.setOwnerWorker(null);
            fresh.setLeaseExpiresAt(null);
            clearFailureMetadata(fresh);
            runRepository.save(fresh);
            log.info("Run {} converged to CANCELLED after cancel-requested ack", runId);
            return;
        }

        if (success) {
            fresh.setStatus(RunStatus.SUCCEEDED);
            fresh.setNextAttemptAt(null);
            fresh.setLeaseToken(null);
            fresh.setOwnerWorker(null);
            fresh.setLeaseExpiresAt(null);
            clearFailureMetadata(fresh);
            markOnceJobTerminal(fresh, JobStatus.COMPLETED);
            log.info("Run {} completed successfully", runId);
        } else {
            fresh.setAttemptCount(attemptsMade);
            fresh.setLeaseToken(null);
            fresh.setOwnerWorker(null);
            fresh.setLeaseExpiresAt(null);
            if (decision == RetryDecision.NO_RETRY) {
                LocalDateTime now = LocalDateTime.now();
                fresh.setStatus(RunStatus.FAILED);
                fresh.setExhaustedAt(null);
                fresh.setNextAttemptAt(null);
                fresh.setFailureCategory(classification.category());
                fresh.setDeadLetteredAt(now);
                fresh.setDeadLetterReason(classification.sanitizedMessage());
                markOnceJobTerminal(fresh, JobStatus.FAILED);
                metrics.deadLettered(classification.category(), false);
            } else if (decision == RetryDecision.EXHAUSTED) {
                LocalDateTime now = LocalDateTime.now();
                fresh.setStatus(RunStatus.EXHAUSTED);
                fresh.setExhaustedAt(now);
                fresh.setNextAttemptAt(null);
                fresh.setFailureCategory(classification.category());
                fresh.setDeadLetteredAt(now);
                fresh.setDeadLetterReason(classification.sanitizedMessage());
                markOnceJobTerminal(fresh, JobStatus.FAILED);
                metrics.retriesExhausted();
                metrics.deadLettered(classification.category(), true);
            } else {
                fresh.setStatus(RunStatus.QUEUED);
                fresh.setNextAttemptAt(nextRetryAt);
                clearFailureMetadata(fresh);
                metrics.retryScheduled();
            }
        }
        runRepository.save(fresh);
        log.info("Run {} status updated to {}", runId, fresh.getStatus());
        if (audit != null) {
            String actor = "system";
            String action = success ? "attempt.succeeded" : "attempt.failed";
            String detail = classification == null ? null : classification.sanitizedMessage();
            audit.audit(actor, action, "run", runId, detail);
        }
    }

    private static void clearFailureMetadata(JobRun run) {
        run.setExhaustedAt(null);
        run.setFailureCategory(null);
        run.setDeadLetteredAt(null);
        run.setDeadLetterReason(null);
    }

    /**
     * Consumes a manual/triggered run after the LEGACY path dispatches it.
     * Legacy dispatch reports its outcome only to {@code job_execution}; the
     * durable row would otherwise stay QUEUED+due and the retry poller would
     * re-dispatch the same logical run every tick (duplicate side effects).
     * Clearing {@code nextAttemptAt} removes it from the due set while keeping
     * the row as audit history for cutover reconciliation. Crash between
     * dispatch and consume still re-fires once — at-least-once, documented.
     *
     * @return false when the run was already consumed, terminal, or gone.
     */
    @Transactional
    public boolean consumeLegacyDispatch(Long runId) {
        log.info("Consuming legacy-dispatched run {}", runId);
        Optional<JobRun> opt = runRepository.findByIdForUpdate(runId);
        if (opt.isEmpty()) {
            log.debug("Run {} not found for legacy dispatch consumption", runId);
            return false;
        }
        JobRun run = opt.get();
        if (run.getStatus() != RunStatus.QUEUED) {
            log.debug("Run {} not in QUEUED status, skipping legacy dispatch consumption", runId);
            return false;
        }
        run.setNextAttemptAt(null);
        run.setLeaseToken(null);
        run.setOwnerWorker(null);
        run.setLeaseExpiresAt(null);
        runRepository.save(run);
        log.info("Consumed legacy-dispatched run {} (outcome lives in job_execution)", runId);
        if (audit != null) {
            String actor = "system";
            audit.audit(actor, "run.legacy_consume", "run", runId, null);
        }
        return true;
    }

    @Transactional(readOnly = true)
    public List<JobRun> dueRetries(LocalDateTime now, int limit) {
        log.debug("Fetching due retries (now={}, limit={})", now, limit);
        return runRepository.findDueForDispatch(
                RunStatus.QUEUED, now, JobStatus.ACTIVE,
                PageRequest.of(0, Math.max(1, limit))).getContent();
    }

    /**
     * Orphaned QUEUED runs (no {@code nextAttemptAt}) for ACTIVE jobs only,
     * oldest-first. Only the durable path calls this: a null deadline is the
     * legacy "consumed" marker, so in durable mode these rows would otherwise
     * sit QUEUED forever. Parked jobs resume via their persisted deadline or
     * are recovered here once the job is active again.
     */
    @Transactional(readOnly = true)
    public List<JobRun> orphanedQueued(int limit) {
        log.debug("Fetching orphaned queued runs (limit={})", limit);
        return runRepository.findOrphanedForDispatch(
                RunStatus.QUEUED, JobStatus.ACTIVE,
                PageRequest.of(0, Math.max(1, limit))).getContent();
    }

    /**
     * A ONCE job has exactly one run; when that run reaches a terminal state the
     * job itself is done. CRON jobs stay ACTIVE for future occurrences.
     */
    private void markOnceJobTerminal(JobRun run, JobStatus terminal) {
        Job job = run.getJob();
        if (job != null && ScheduleType.ONCE == job.getScheduleType()) {
            job.setStatus(terminal);
        }
    }

    private String truncate(String s) {
        if (s == null) return null;
        return s.length() <= 65536 ? s : s.substring(0, 65536) + "...[truncated]";
    }
}
