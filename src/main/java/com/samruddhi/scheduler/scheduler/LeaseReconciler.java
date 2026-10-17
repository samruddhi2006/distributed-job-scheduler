package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.entity.AttemptStatus;
import com.samruddhi.scheduler.entity.JobAttempt;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.metrics.SchedulerMetrics;
import com.samruddhi.scheduler.repository.JobAttemptRepository;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.service.RetryPolicy;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Lease reconciler (Phase 4, hardened Phase 1 §5.5). Recovers RUNNING runs
 * whose lease expired: marks the in-flight attempt TIMED_OUT (never assumes
 * side effects stopped) and either requeues with persisted full-jitter
 * backoff or — when the reserved slot consumed the final attempt — marks the
 * run FAILED. Exhausted runs are never revived.
 *
 * <p>Bounded: one small oldest-first page per tick, so row locks stay short
 * and a large backlog drains across ticks instead of wedging one giant
 * transaction. ShedLock-guarded maintenance; DB claims stay authoritative.
 */
@Component
@Profile("scheduler")
public class LeaseReconciler {

    private static final Logger log = LoggerFactory.getLogger(LeaseReconciler.class);

    private final JobRunRepository runRepository;
    private final JobAttemptRepository attemptRepository;
    private final JobRepository jobRepository;
    private final SchedulerMetrics metrics;
    private final RetryPolicy retryPolicy;
    private final TransactionTemplate runTx;
    private final int batchSize;

    public LeaseReconciler(JobRunRepository runRepository, JobAttemptRepository attemptRepository,
                           JobRepository jobRepository, SchedulerMetrics metrics, RetryPolicy retryPolicy,
                           PlatformTransactionManager txManager,
                           @Value("${scheduler.reconciler-batch-size:50}") int batchSize) {
        this.runRepository = runRepository;
        this.attemptRepository = attemptRepository;
        this.jobRepository = jobRepository;
        this.metrics = metrics;
        this.retryPolicy = retryPolicy;
        this.runTx = new TransactionTemplate(txManager);
        this.runTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.batchSize = Math.max(1, batchSize);
    }

    @Scheduled(fixedDelayString = "${scheduler.reconciler-ms:30000}")
    @SchedulerLock(name = "leaseReconciler", lockAtMostFor = "50s", lockAtLeastFor = "5s")
    public void reconcile() {
        // No ambient transaction: the due-set read is lock-free and every run
        // reconciles in its OWN short transaction, so a poisoned run rolls
        // back only itself and a large backlog drains across ticks instead of
        // wedging one giant transaction.
        try {
            List<Long> expiredIds = runRepository.findByStatusAndLeaseExpiresAtBefore(
                            RunStatus.RUNNING, LocalDateTime.now(),
                            PageRequest.of(0, batchSize,
                                    Sort.by(Sort.Direction.ASC, "leaseExpiresAt").and(Sort.by("id"))))
                    .map(JobRun::getId).getContent();
            int requeued = 0, exhausted = 0, skipped = 0;
            for (Long runId : expiredIds) {
                try {
                    Boolean result = runTx.execute(status -> reconcileOne(runId));
                    if (result == null) skipped++;
                    else if (result) requeued++;
                    else exhausted++;
                } catch (Exception e) {
                    // One poisoned run must not defer recovery of the rest;
                    // it will be retried on the next tick.
                    log.error("Lease reconciliation failed for run {}", runId, e);
                }
            }
            if (!expiredIds.isEmpty()) log.info(
                    "Reconciler processed {} expired run(s): {} requeued, {} exhausted, {} skipped (raced)",
                    expiredIds.size(), requeued, exhausted, skipped);
        } catch (Exception e) {
            log.error("Lease reconciliation failed", e);
        }
    }

    /**
     * Reconciles one run inside the caller's transaction.
     *
     * @return true when requeued, false when terminal, null when another
     *         actor (claim/renew/ack) won the race and the run is no longer
     *         expired — safe to skip, never an error.
     */
    private Boolean reconcileOne(Long runId) {
        JobRun run = runRepository.findByIdForUpdate(runId).orElse(null);
        if (run == null || run.getStatus() != RunStatus.RUNNING) return null;
        if (run.getLeaseExpiresAt() != null && run.getLeaseExpiresAt().isAfter(LocalDateTime.now())) {
            return null;
        }
        // Cancel-requested runs converge to CANCELLED, never requeued.
        if (Boolean.TRUE.equals(run.getCancelRequested())) {
            run.setStatus(RunStatus.CANCELLED);
            run.setNextAttemptAt(null);
            run.setLeaseToken(null);
            run.setOwnerWorker(null);
            runRepository.save(run);
            log.info("Reconciler converged cancel-requested run {} to CANCELLED", run.getId());
            return false;
        }
        // Correction 2: the expired claim holds a RESERVED attempt slot
        // (attempt_count was incremented at claim time). If no attempt row
        // exists for it — e.g. ambiguous timeout where the worker may have
        // started but never acked — record a TIMED_OUT row so history is
        // complete and the slot is never silently reused.
        UUID expiredToken = run.getLeaseToken();
        int reserved = run.getAttemptCount() == null ? 0 : run.getAttemptCount();
        List<JobAttempt> attempts = attemptRepository.findByRunIdOrderByAttemptNumberAsc(run.getId());
        boolean slotRecorded = attempts.stream()
                .anyMatch(a -> a.getAttemptNumber() != null && a.getAttemptNumber() == reserved);
        if (!slotRecorded && reserved > 0 && expiredToken != null) {
            JobAttempt orphan = JobAttempt.builder()
                    .run(run)
                    .attemptNumber(reserved)
                    .worker(run.getOwnerWorker())
                    .leaseToken(expiredToken)
                    .status(AttemptStatus.TIMED_OUT)
                    .error("Lease expired; worker may still have executed (ambiguous outcome)")
                    .endedAt(LocalDateTime.now())
                    .build();
            attemptRepository.save(orphan);
            metrics.attemptTimedOut();
        } else {
            // Mark latest non-terminal attempt TIMED_OUT (history preserved).
            for (int i = attempts.size() - 1; i >= 0; i--) {
                JobAttempt a = attempts.get(i);
                if (a.getStatus() == AttemptStatus.CLAIMED || a.getStatus() == AttemptStatus.RUNNING) {
                    a.setStatus(AttemptStatus.TIMED_OUT);
                    a.setEndedAt(LocalDateTime.now());
                    a.setError("Lease expired; presumed orphaned (side effects may still have run)");
                    attemptRepository.save(a);
                    metrics.attemptTimedOut();
                    break;
                }
            }
        }
        // Exhaustion: the reserved slot consumed the final attempt, so the run
        // is FAILED — never revived. Otherwise requeue with the same
        // full-jitter backoff the normal ack path uses (zero-based index).
        int attemptsMade = reserved;
        int maxAttempts = run.getMaxAttempts() <= 0 ? 1 : run.getMaxAttempts();
        if (attemptsMade >= maxAttempts) {
            run.setAttemptCount(attemptsMade);
            run.setStatus(RunStatus.FAILED);
            run.setNextAttemptAt(null);
            run.setLeaseToken(null);
            run.setOwnerWorker(null);
            runRepository.save(run);
            metrics.attemptFailed();
            log.warn("Expired run {} exhausted all {}/{} attempts -> FAILED", run.getId(), attemptsMade, maxAttempts);
            return false;
        }
        // Session-safe: the paged fetch does not join-fetch the job, and this
        // instance is also constructed directly in integration tests (no TX
        // proxy), so never touch the lazy run.job association here. The id is
        // readable off the uninitialized proxy; the row is loaded separately.
        long base = retryPolicy.getBaseDelaySeconds();
        if (run.getJob() != null && run.getJob().getId() != null) {
            Integer configured = jobRepository.findById(run.getJob().getId())
                    .map(j -> j.getRetryDelaySeconds()).orElse(null);
            if (configured != null && configured >= 1) base = configured;
        }
        run.setStatus(RunStatus.QUEUED);
        run.setNextAttemptAt(retryPolicy.nextAttemptAt(attemptsMade, base));
        run.setLeaseToken(null);
        run.setOwnerWorker(null);
        runRepository.save(run);
        metrics.reconcilerRequeued();
        log.warn("Requeued expired run {} (attempts={}/{}, nextAttemptAt={})",
                run.getId(), attemptsMade, maxAttempts, run.getNextAttemptAt());
        return true;
    }
}
