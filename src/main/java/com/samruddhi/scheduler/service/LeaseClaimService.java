package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.repository.JobRunRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

/**
 * Durable claim/lease protocol (Phase 4, correctness core).
 * ShedLock only keeps maintenance tasks efficient; THESE methods own correctness:
 * atomic claim before dispatch, fencing token on every transition, expiry recovery.
 */
@Service
public class LeaseClaimService {

    private static final Logger log = LoggerFactory.getLogger(LeaseClaimService.class);
    private static final long LEASE_SECONDS = 60;

    private final JobRunRepository runRepository;

    public LeaseClaimService(JobRunRepository runRepository) {
        this.runRepository = runRepository;
    }

    /** Atomically claims a QUEUED+due run for a worker. Returns empty if lost the race. */
    @Transactional
    public Optional<Claim> claimDueRun(Long runId, Worker worker) {
        Optional<JobRun> opt = runRepository.findById(runId);
        if (opt.isEmpty()) return Optional.empty();
        JobRun run = opt.get();
        if (run.getStatus() != RunStatus.QUEUED) return Optional.empty();
        if (run.getNextAttemptAt() != null && run.getNextAttemptAt().isAfter(LocalDateTime.now())) {
            return Optional.empty();
        }
        UUID token = UUID.randomUUID();
        run.setStatus(RunStatus.RUNNING);
        run.setOwnerWorker(worker);
        run.setLeaseToken(token);
        run.setFencing(run.getFencing() == null ? 1 : run.getFencing() + 1);
        run.setLeaseExpiresAt(LocalDateTime.now().plusSeconds(LEASE_SECONDS));
        run.setAttemptCount((run.getAttemptCount() == null ? 0 : run.getAttemptCount()) + 1);
        runRepository.save(run);
        log.info("Claimed run {} for worker {} (fencing={}, attempt={})",
                runId, worker.getWorkerName(), run.getFencing(), run.getAttemptCount());
        return Optional.of(new Claim(runId, token, run.getFencing(), run.getAttemptCount()));
    }

    /** Worker heartbeat for long runs; only the current token may renew. */
    @Transactional
    public boolean renewLease(Long runId, UUID token) {
        Optional<JobRun> opt = runRepository.findById(runId);
        if (opt.isEmpty()) return false;
        JobRun run = opt.get();
        if (!token.equals(run.getLeaseToken())) {
            log.warn("Lease renew rejected for run {} (stale token)", runId);
            return false;
        }
        run.setLeaseExpiresAt(LocalDateTime.now().plusSeconds(LEASE_SECONDS));
        runRepository.save(run);
        return true;
    }

    /** Validates ownership before recording completion (I2/I4). */
    public boolean ownsLease(JobRun run, UUID token) {
        return token != null && token.equals(run.getLeaseToken());
    }

    public record Claim(Long runId, UUID leaseToken, long fencing, int attemptNumber) {}
}
