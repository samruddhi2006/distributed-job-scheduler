package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.entity.AttemptStatus;
import com.samruddhi.scheduler.entity.JobAttempt;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.metrics.SchedulerMetrics;
import com.samruddhi.scheduler.repository.JobAttemptRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Lease reconciler (Phase 4). Recovers RUNNING runs whose lease expired:
 * marks the in-flight attempt TIMED_OUT (never assumes side effects stopped)
 * and requeues the run for another attempt. ShedLock-guarded maintenance.
 */
@Component
@Profile("scheduler")
public class LeaseReconciler {

    private static final Logger log = LoggerFactory.getLogger(LeaseReconciler.class);

    private final JobRunRepository runRepository;
    private final JobAttemptRepository attemptRepository;
    private final SchedulerMetrics metrics;

    public LeaseReconciler(JobRunRepository runRepository, JobAttemptRepository attemptRepository,
                           SchedulerMetrics metrics) {
        this.runRepository = runRepository;
        this.attemptRepository = attemptRepository;
        this.metrics = metrics;
    }

    @Scheduled(fixedDelayString = "${scheduler.reconciler-ms:30000}")
    @SchedulerLock(name = "leaseReconciler", lockAtMostFor = "50s", lockAtLeastFor = "5s")
    @Transactional
    public void reconcile() {
        try {
            List<JobRun> expired = runRepository.findByStatusAndLeaseExpiresAtBefore(RunStatus.RUNNING, LocalDateTime.now());
            for (JobRun run : expired) {
                // Cancel-requested runs converge to CANCELLED, never requeued.
                if (Boolean.TRUE.equals(run.getCancelRequested())) {
                    run.setStatus(RunStatus.CANCELLED);
                    run.setNextAttemptAt(null);
                    run.setLeaseToken(null);
                    run.setOwnerWorker(null);
                    runRepository.save(run);
                    log.info("Reconciler converged cancel-requested run {} to CANCELLED", run.getId());
                    continue;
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
                    attempts = attemptRepository.findByRunIdOrderByAttemptNumberAsc(run.getId());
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
                run.setStatus(RunStatus.QUEUED);
                run.setNextAttemptAt(LocalDateTime.now());
                run.setLeaseToken(null);
                run.setOwnerWorker(null);
                runRepository.save(run);
                metrics.reconcilerRequeued();
                log.warn("Requeued expired run {} (attempts={})", run.getId(), run.getAttemptCount());
            }
            if (!expired.isEmpty()) log.info("Reconciler requeued {} expired run(s)", expired.size());
        } catch (Exception e) {
            log.error("Lease reconciliation failed", e);
        }
    }
}
