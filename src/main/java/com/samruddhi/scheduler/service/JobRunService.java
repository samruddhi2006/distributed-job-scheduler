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

    public JobRunService(JobRunRepository runRepository,
                         JobAttemptRepository attemptRepository,
                         RetryPolicy retryPolicy, SchedulerMetrics metrics) {
        this.runRepository = runRepository;
        this.attemptRepository = attemptRepository;
        this.retryPolicy = retryPolicy;
        this.metrics = metrics;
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
            return runRepository.saveAndFlush(run);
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
        JobRun fresh = runRepository.findByIdForUpdate(runId)
                .orElseThrow(() -> new IllegalStateException("Run vanished: " + runId));
        if (fresh.getLeaseToken() == null || !fresh.getLeaseToken().equals(leaseToken)
                || fresh.getFencing() == null || fresh.getFencing() != expectedFencing) {
            log.warn("Stale lease ack rejected for run {} (fencing/token mismatch, nothing recorded)", runId);
            metrics.staleAckRejected();
            return;
        }
        if (fresh.getStatus() == RunStatus.SUCCEEDED || fresh.getStatus() == RunStatus.FAILED
                || fresh.getStatus() == RunStatus.CANCELLED) {
            log.warn("Ack rejected for run {} (already terminal {})", runId, fresh.getStatus());
            metrics.staleAckRejected();
            return;
        }
        if (attemptRepository.findByRunIdAndAttemptNumber(runId, attemptNumber).isPresent()) {
            log.warn("Duplicate ack for run {} attempt {} ignored (idempotent)", runId, attemptNumber);
            metrics.staleAckRejected();
            return;
        }
        JobAttempt attempt = JobAttempt.builder()
                .run(fresh)
                .attemptNumber(attemptNumber)
                .worker(worker)
                .leaseToken(leaseToken)
                .status(success ? AttemptStatus.SUCCEEDED : AttemptStatus.FAILED)
                .output(truncate(output))
                .error(truncate(error))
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
        if (success) metrics.attemptSucceeded(); else metrics.attemptFailed();

        // Cooperative cancel wins over the ack: the attempt is recorded for
        // history, but the run converges to CANCELLED, never SUCCEEDED.
        if (Boolean.TRUE.equals(fresh.getCancelRequested())) {
            fresh.setStatus(RunStatus.CANCELLED);
            fresh.setNextAttemptAt(null);
            fresh.setLeaseToken(null);
            fresh.setOwnerWorker(null);
            runRepository.save(fresh);
            log.info("Run {} converged to CANCELLED after cancel-requested ack", runId);
            return;
        }

        if (success) {
            fresh.setStatus(RunStatus.SUCCEEDED);
            fresh.setNextAttemptAt(null);
        } else {
            int attemptsMade = Math.max(
                    fresh.getAttemptCount() == null ? 0 : fresh.getAttemptCount(), attemptNumber);
            fresh.setAttemptCount(attemptsMade);
            if (attemptsMade >= fresh.getMaxAttempts()) {
                fresh.setStatus(RunStatus.FAILED);
                fresh.setNextAttemptAt(null);
            } else {
                // zero-based retry index = attemptsMade (attempt 1 done -> n=0 for next delay).
                // The job's own retryDelaySeconds is the base; the global cap still applies.
                Integer configured = fresh.getJob() != null ? fresh.getJob().getRetryDelaySeconds() : null;
                long base = configured == null || configured < 1
                        ? retryPolicy.getBaseDelaySeconds() : configured;
                fresh.setStatus(RunStatus.QUEUED);
                fresh.setNextAttemptAt(retryPolicy.nextAttemptAt(attemptsMade, base));
                fresh.setLeaseToken(null);
                fresh.setOwnerWorker(null);
            }
        }
        runRepository.save(fresh);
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
        Optional<JobRun> opt = runRepository.findByIdForUpdate(runId);
        if (opt.isEmpty()) return false;
        JobRun run = opt.get();
        if (run.getStatus() != RunStatus.QUEUED) return false;
        run.setNextAttemptAt(null);
        run.setLeaseToken(null);
        run.setOwnerWorker(null);
        runRepository.save(run);
        log.info("Consumed legacy-dispatched run {} (outcome lives in job_execution)", runId);
        return true;
    }

    @Transactional(readOnly = true)
    public List<JobRun> dueRetries(LocalDateTime now, int limit) {
        // Bounded oldest-first page: deterministic under concurrency and safe
        // against unbounded result sets no matter how large the backlog grows.
        return runRepository.findByStatusAndNextAttemptAtBefore(
                RunStatus.QUEUED, now,
                PageRequest.of(0, Math.max(1, limit),
                        Sort.by(Sort.Direction.ASC, "nextAttemptAt").and(Sort.by("id"))))
                .getContent();
    }

    /**
     * Orphaned QUEUED runs (no {@code nextAttemptAt}), oldest-first. Only the
     * durable path calls this: a null deadline is the legacy "consumed" marker,
     * so in durable mode these rows would otherwise sit QUEUED forever.
     */
    @Transactional(readOnly = true)
    public List<JobRun> orphanedQueued(int limit) {
        return runRepository.findByStatusAndNextAttemptAtIsNull(
                RunStatus.QUEUED,
                PageRequest.of(0, Math.max(1, limit), Sort.by(Sort.Direction.ASC, "id")))
                .getContent();
    }

    private String truncate(String s) {
        if (s == null) return null;
        return s.length() <= 65536 ? s : s.substring(0, 65536) + "...[truncated]";
    }
}
