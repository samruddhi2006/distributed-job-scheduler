package com.samruddhi.scheduler.repository;

import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.RunStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface JobRunRepository extends JpaRepository<JobRun, Long>,
        org.springframework.data.jpa.repository.JpaSpecificationExecutor<JobRun> {

    Optional<JobRun> findByJobIdAndOccurrenceKey(Long jobId, String occurrenceKey);

    Optional<JobRun> findByIdempotencyKey(String idempotencyKey);

    long countByStatus(RunStatus status);

    long countByJobIdAndStatus(Long jobId, RunStatus status);

    /**
     * Due retries, oldest-first with stable id tiebreak so bounded pages are
     * deterministic and no due run starves behind newer ones. Always call with
     * a bounded {@link Pageable}; the scheduler caps the page size.
     */
    Page<JobRun> findByStatusAndNextAttemptAtBefore(RunStatus status, LocalDateTime time, Pageable pageable);

    /**
     * QUEUED runs with no deadline. A QUEUED row whose {@code nextAttemptAt} is
     * null is a cutover artifact: legacy dispatch cleared the deadline as its
     * "already consumed" marker. In durable mode nothing consumes them, so the
     * retry poller explicitly recovers them instead of leaving them stuck.
     */
    Page<JobRun> findByStatusAndNextAttemptAtIsNull(RunStatus status, Pageable pageable);

    boolean existsByJobId(Long jobId);

    /**
     * Oldest queued deadline, for the queue-age gauge. Single indexed scalar;
     * cheap to evaluate on every Prometheus scrape.
     */
    @Query("select min(r.nextAttemptAt) from JobRun r where r.status = :status and r.nextAttemptAt is not null")
    Optional<LocalDateTime> oldestQueuedAt(@Param("status") RunStatus status);

    /**
     * Expired leases, oldest-first with stable id tiebreak. Always called with
     * a small bounded {@link Pageable}: reconciliation must never scan an
     * unbounded backlog inside one transaction.
     */
    Page<JobRun> findByStatusAndLeaseExpiresAtBefore(RunStatus status, LocalDateTime time, Pageable pageable);

    boolean existsByJobIdAndStatusIn(Long jobId, List<RunStatus> statuses);

    boolean existsByJobIdAndStatusInAndIdNot(Long jobId, List<RunStatus> statuses, Long id);

    /**
     * Row-locked read for atomic claim/release (corrections 1-2). The lock
     * serializes racing schedulers: the loser blocks until the winner commits,
     * then re-checks status and safely returns empty. Avoids non-portable
     * bulk-update path expressions on associations.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from JobRun r where r.id = :id")
    Optional<JobRun> findByIdForUpdate(Long id);

    /** Dispatcher fetch: run + job in one query (open-in-view is off). */
    @Query("select r from JobRun r join fetch r.job where r.id = :id")
    Optional<JobRun> findRunWithJob(Long id);


}
