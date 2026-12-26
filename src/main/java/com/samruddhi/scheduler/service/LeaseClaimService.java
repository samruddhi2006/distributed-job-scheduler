package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerLiveness;
import com.samruddhi.scheduler.entity.WorkerStatus;
import com.samruddhi.scheduler.metrics.SchedulerMetrics;
import com.samruddhi.scheduler.repository.JobAttemptRepository;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.repository.WorkerRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import com.samruddhi.scheduler.service.AuditService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

/**
 * Durable claim/lease protocol (correctness core; ShedLock is maintenance only).
 *
 * <p>Claim sequence (correction 1): caller selects a healthy worker FIRST, then
 * claims with that worker assigned — token, fencing+1 and reserved attempt slot
 * commit atomically under a row lock. Exactly one scheduler wins; losers see
 * non-QUEUED state after the winner commits and return empty.
 *
 * <p>Attempt accounting (correction 2): the claim reserves attempt slot
 * {@code attemptCount+1}. A dispatch proven UNSENT (connection refused, DNS,
 * no route — never left the scheduler) releases the slot via
 * {@link #releaseUnsentClaim} without consuming it. An AMBIGUOUS outcome
 * (timeout after connect, 5xx, no response) assumes the work MAY have started:
 * the claim is left RUNNING for the reconciler, which records a TIMED_OUT
 * attempt for the reserved slot. The counter is never blindly decremented on
 * ambiguous paths, so duplicate side effects cannot slip through silently.
 */
@Service
public class LeaseClaimService {

    private static final Logger log = LoggerFactory.getLogger(LeaseClaimService.class);
    static final long LEASE_SECONDS = 60;

    private final JobRunRepository runRepository;
    private final JobAttemptRepository attemptRepository;
    private final JobRepository jobRepository;
    private final WorkerRepository workerRepository;
    private final SchedulerMetrics metrics;
    private final AuditService audit;

    @Value("${scheduler.lease-seconds:60}")
    private long leaseSeconds = LEASE_SECONDS;

    @jakarta.annotation.PostConstruct
    void validateLeaseConfiguration() {
        if (leaseSeconds < 1) {
            throw new IllegalArgumentException("scheduler.lease-seconds must be >= 1");
        }
    }

    public LeaseClaimService(JobRunRepository runRepository, JobAttemptRepository attemptRepository,
                             JobRepository jobRepository, WorkerRepository workerRepository,
                             SchedulerMetrics metrics, AuditService audit) {
        this.runRepository = runRepository;
        this.attemptRepository = attemptRepository;
        this.jobRepository = jobRepository;
        this.workerRepository = workerRepository;
        this.metrics = metrics;
        this.audit = audit;
    }

    /**
     * Overlap-safe claim (Phase 1, §5.3). Locks the parent job row FIRST, then
     * the run row (consistent {@code job → run} lock order across all
     * schedulers), and re-checks the overlap policy while holding both locks.
     * Concurrent dispatchers for different runs of the same
     * {@code allowOverlap=false} job serialize on the job row: the loser sees
     * the winner's committed RUNNING state and defers. Correct across
     * scheduler instances, not just threads in one JVM.
     *
     * @param allowOverlap the job's current overlap flag (read by the caller
     *                     from the fetched job)
     */
    @Transactional
    public Optional<Claim> claimDueRunForJob(Long jobId, Long runId, Worker worker, boolean allowOverlap) {
        // Lock order stays job -> worker -> run. The worker lock serializes
        // concurrent capacity checks so two claims cannot overbook one worker.
        Optional<com.samruddhi.scheduler.entity.Job> jobOpt = jobRepository.findByIdForUpdate(jobId);
        if (jobOpt.isEmpty()) return Optional.empty();
        Optional<Worker> lockedOpt = workerRepository.findByIdForUpdate(worker.getId());
        if (lockedOpt.isEmpty()) return Optional.empty();
        Worker locked = lockedOpt.get();
        if (!isAssignable(locked, jobOpt.get().getType()) || !hasCapacity(locked)) {
            log.debug("Claim rejected for run {}: worker {} not healthy/capable/capacity-available",
                    runId, locked.getWorkerName());
            return Optional.empty();
        }
        Optional<Claim> claimed = claimDueRun(runId, locked);
        if (claimed.isEmpty()) return Optional.empty();
        if (!allowOverlap && hasSiblingActiveRun(jobId, runId)) {
            // Lost the overlap race: undo this claim without consuming the
            // attempt slot (same semantics as a proven-unsent release).
            releaseUnsentClaim(runId, claimed.get().leaseToken());
            log.debug("Overlap race lost for run {} (job {}), claim rolled back", runId, jobId);
            return Optional.empty();
        }
        return claimed;
    }

    static boolean isAssignable(Worker worker, com.samruddhi.scheduler.entity.JobType type) {
        return worker != null
                && worker.isEnabled()
                && !worker.isDraining()
                && worker.getStatus() == WorkerStatus.ACTIVE
                && worker.getLiveness() == WorkerLiveness.ONLINE
                && WorkerSelectionService.supportsType(worker.getCapabilities(), type);
    }

    private boolean hasCapacity(Worker worker) {
        Integer max = worker.getMaxConcurrency();
        if (max == null || max <= 0) return true;
        return runRepository.countByOwnerWorkerIdAndStatus(worker.getId(), RunStatus.RUNNING) < max;
    }

    private boolean hasSiblingActiveRun(Long jobId, Long runId) {
        // Only a RUNNING sibling blocks: it holds a live lease. QUEUED
        // siblings must NOT block — they are just future work waiting their
        // turn, and counting them causes mutual deferral: with two QUEUED runs
        // coexisting (normal for manual triggers), each claimant would see the
        // other as "active" and roll back, so nothing could ever dispatch.
        // The loser of a race stays QUEUED+due and retries on later ticks,
        // serializing behind the winner until it completes.
        return runRepository.existsByJobIdAndStatusInAndIdNot(
                jobId, java.util.List.of(RunStatus.RUNNING), runId);
    }

    /** Atomically claims a QUEUED+due run for an already-selected worker. */
    @Transactional
    public Optional<Claim> claimDueRun(Long runId, Worker worker) {
        var timer = metrics.startClaimTimer();
        try {
            Optional<JobRun> opt = runRepository.findByIdForUpdate(runId);
            if (opt.isEmpty()) return Optional.empty();
            JobRun run = opt.get();
            if (run.getStatus() != RunStatus.QUEUED) return Optional.empty();
            if (Boolean.TRUE.equals(run.getCancelRequested())) return Optional.empty();
            if (run.getNextAttemptAt() != null && run.getNextAttemptAt().isAfter(LocalDateTime.now())) {
                return Optional.empty();
            }
            UUID token = UUID.randomUUID();
            run.setStatus(RunStatus.RUNNING);
            run.setOwnerWorker(worker);
            run.setLeaseToken(token);
            run.setFencing(run.getFencing() == null ? 1 : run.getFencing() + 1);
            run.setLeaseExpiresAt(LocalDateTime.now().plusSeconds(leaseSeconds));
            run.setAttemptCount((run.getAttemptCount() == null ? 0 : run.getAttemptCount()) + 1);
            runRepository.save(run);
            metrics.runClaimed();
            log.info("Claimed run {} for worker {} (fencing={}, attempt={})",
                    runId, worker.getWorkerName(), run.getFencing(), run.getAttemptCount());
            String actor = worker != null ? worker.getWorkerName() : "system";
            if (audit != null) {
                audit.audit(actor, "run.claimed", "run", runId, null);
            }
            return Optional.of(new Claim(runId, token, run.getFencing(), run.getAttemptCount()));
        } finally {
            metrics.stopClaimTimer(timer);
        }
    }

    /**
     * Releases a claim whose request provably never reached the worker.
     * Restores QUEUED + attempt slot; keeps fencing monotonic. Returns false
     * when the slot was already consumed (attempt row exists) or the token
     * does not match — caller must then treat the outcome as ambiguous.
     */
    @Transactional
    public boolean releaseUnsentClaim(Long runId, UUID token) {
        Optional<JobRun> opt = runRepository.findByIdForUpdate(runId);
        if (opt.isEmpty()) return false;
        JobRun run = opt.get();
        if (run.getStatus() != RunStatus.RUNNING || !token.equals(run.getLeaseToken())) {
            log.warn("Unsent-release rejected for run {} (not owner)", runId);
            return false;
        }
        int reserved = run.getAttemptCount() == null ? 0 : run.getAttemptCount();
        if (attemptRepository.findByRunIdAndAttemptNumber(runId, reserved).isPresent()) {
            log.warn("Unsent-release rejected for run {} (attempt {} already recorded)", runId, reserved);
            return false;
        }
        run.setAttemptCount(Math.max(0, reserved - 1));
        run.setLeaseToken(null);
        run.setOwnerWorker(null);
        run.setLeaseExpiresAt(null);
        if (Boolean.TRUE.equals(run.getCancelRequested())) {
            // No request reached the worker, so cancellation can complete
            // durably without waiting for a lease to expire.
            run.setStatus(RunStatus.CANCELLED);
            run.setNextAttemptAt(null);
            runRepository.save(run);
            log.info("Released unsent claim for run {} to CANCELLED (cancel requested)", runId);
            String actor = run.getOwnerWorker() != null ? run.getOwnerWorker().getWorkerName() : "system";
            if (audit != null) {
                audit.audit(actor, "run.release", "run", runId, null);
            }
            return true;
        }
        run.setStatus(RunStatus.QUEUED);
        run.setNextAttemptAt(LocalDateTime.now());
        runRepository.save(run);
        log.info("Released unsent claim for run {} (slot {} restored)", runId, reserved);
        if (audit != null) {
            String actor = run.getOwnerWorker() != null ? run.getOwnerWorker().getWorkerName() : "system";
            audit.audit(actor, "run.release", "run", runId, null);
        }
        return true;
    }

    /**
     * Worker heartbeat for long runs. Row-locked and conditional: only the
     * current token holder of a still-RUNNING run may extend the lease, so a
     * renewal racing a reconciler/ack cannot resurrect a requeued or terminal
     * run.
     */
    @Transactional
    public boolean renewLease(Long runId, UUID token) {
        Optional<JobRun> opt = runRepository.findByIdForUpdate(runId);
        if (opt.isEmpty()) return false;
        JobRun run = opt.get();
        if (run.getStatus() != RunStatus.RUNNING) {
            log.warn("Lease renew rejected for run {} (status={}, not RUNNING)", runId, run.getStatus());
            metrics.leaseRenewalRejected();
            return false;
        }
        if (!token.equals(run.getLeaseToken())) {
            log.warn("Lease renew rejected for run {} (stale token)", runId);
            metrics.leaseRenewalRejected();
            return false;
        }
        if (Boolean.TRUE.equals(run.getCancelRequested())) {
            // Cancellation revokes future renewals; the lease drains naturally
            // and the reconciler/ack converges the run to CANCELLED.
            log.info("Lease renew rejected for run {} (cancel requested)", runId);
            metrics.leaseRenewalRejected();
            return false;
        }
        run.setLeaseExpiresAt(LocalDateTime.now().plusSeconds(leaseSeconds));
        runRepository.save(run);
        metrics.leaseRenewed();
        if (audit != null) {
            String actor = run.getOwnerWorker() != null ? run.getOwnerWorker().getWorkerName() : "system";
            audit.audit(actor, "run.lease_renewed", "run", runId, null);
        }
        return true;
    }

    /** Validates ownership before recording completion (I2/I4). */
    public boolean ownsLease(JobRun run, UUID token) {
        return token != null && token.equals(run.getLeaseToken());
    }

    public record Claim(Long runId, UUID leaseToken, long fencing, int attemptNumber) {}
}
