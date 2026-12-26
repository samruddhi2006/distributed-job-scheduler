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

    List<JobRun> findByJobIdAndStatus(Long jobId, RunStatus status);

    Optional<JobRun> findByIdempotencyKey(String idempotencyKey);

    long countByStatus(RunStatus status);

    long countByStatusAndAttemptCountGreaterThan(RunStatus status, Integer attemptCount);

    long countByDeadLetteredAtIsNotNull();

    @Query("""
            select r.failureCategory, count(r) from JobRun r
            where r.deadLetteredAt is not null
            group by r.failureCategory
            """)
    List<Object[]> countDeadLettersByFailureCategory();

    long countByJobIdAndStatus(Long jobId, RunStatus status);

    /** Exact public PENDING subset: queued with no attempt yet. */
    long countByStatusAndAttemptCount(RunStatus status, Integer attemptCount);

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

    /**
     * Runnable due queue rows ordered by due time, then priority and id.
     * Joins the job only for filtering/ordering (no fetch join) so pagination
     * keeps a portable count query; the dispatcher reloads run + job itself.
     */
    @Query("""
            select r from JobRun r join r.job j
            where r.status = :status
              and r.nextAttemptAt is not null
              and r.nextAttemptAt <= :now
              and j.status = :jobStatus
            order by r.nextAttemptAt asc, j.priority desc, r.id asc
            """)
    Page<JobRun> findDueForDispatch(@Param("status") RunStatus status,
                                    @Param("now") LocalDateTime now,
                                    @Param("jobStatus") com.samruddhi.scheduler.entity.JobStatus jobStatus,
                                    Pageable pageable);

    /** Orphaned runnable rows (null nextAttemptAt) for ACTIVE jobs only. */
    @Query("""
            select r from JobRun r join r.job j
            where r.status = :status
              and r.nextAttemptAt is null
              and j.status = :jobStatus
            order by r.id asc
            """)
    Page<JobRun> findOrphanedForDispatch(@Param("status") RunStatus status,
                                         @Param("jobStatus") com.samruddhi.scheduler.entity.JobStatus jobStatus,
                                         Pageable pageable);

    /** Runnable QUEUED rows for ACTIVE jobs, including orphaned rows. */
    @Query("""
            select count(r) from JobRun r join r.job j
            where r.status = :status
              and (r.nextAttemptAt is null or r.nextAttemptAt <= :now)
              and j.status = :jobStatus
            """)
    long countRunnableDue(@Param("status") RunStatus status,
                          @Param("now") LocalDateTime now,
                          @Param("jobStatus") com.samruddhi.scheduler.entity.JobStatus jobStatus);

    /** QUEUED rows whose parent job is not ACTIVE (parked/blocked queue). */
    @Query("""
            select count(r) from JobRun r join r.job j
            where r.status = :status and j.status <> :jobStatus
            """)
    long countQueueBlockedByJob(@Param("status") RunStatus status,
                                @Param("jobStatus") com.samruddhi.scheduler.entity.JobStatus jobStatus);

    /** Oldest runnable due deadline for ACTIVE jobs; drives queue-stall alerts. */
    @Query("""
            select min(r.nextAttemptAt) from JobRun r join r.job j
            where r.status = :status
              and r.nextAttemptAt is not null
              and r.nextAttemptAt <= :now
              and j.status = :jobStatus
            """)
    Optional<LocalDateTime> oldestDueActiveAt(@Param("status") RunStatus status,
                                              @Param("now") LocalDateTime now,
                                              @Param("jobStatus") com.samruddhi.scheduler.entity.JobStatus jobStatus);

    /**
     * Per-job queued backlog for queue management. Returns rows of:
     * jobId, jobName, jobStatus, priority, queuedCount, pendingCount,
     * oldestDueAt. Callers pass a bounded Pageable.
     */
    @Query("""
            select j.id, j.name, j.status, j.priority, count(r),
                   sum(case when r.attemptCount = 0 then 1 else 0 end),
                   min(r.nextAttemptAt)
            from JobRun r join r.job j
            where r.status = :status
            group by j.id, j.name, j.status, j.priority
            order by min(r.nextAttemptAt) asc, j.priority desc, j.id asc
            """)
    java.util.List<Object[]> summarizeQueuedByJob(@Param("status") RunStatus status, Pageable pageable);

    /**
     * Ordered QUEUED listing for the queue management API. Runnable/ACTIVE
     * rows come first in due order (priority breaks equal deadlines), then
     * delayed ACTIVE rows, then rows parked behind inactive jobs.
     */
    @Query("""
            select r from JobRun r join r.job j
            where r.status = :status
            order by
              case when j.status = :jobStatus
                        and (r.nextAttemptAt is null or r.nextAttemptAt <= :now) then 0
                   when j.status = :jobStatus then 1
                   else 2 end asc,
              case when j.status = :jobStatus
                        and (r.nextAttemptAt is null or r.nextAttemptAt <= :now)
                   then r.nextAttemptAt else null end asc,
              j.priority desc, r.id asc
            """)
    Page<JobRun> findQueuedForQueue(@Param("status") RunStatus status,
                                    @Param("now") LocalDateTime now,
                                    @Param("jobStatus") com.samruddhi.scheduler.entity.JobStatus jobStatus,
                                    Pageable pageable);

    /** RUNNING listing ordered by soonest lease expiry, then id. */
    @Query("""
            select r from JobRun r join r.job j
            where r.status = :status
            order by r.leaseExpiresAt asc, r.id asc
            """)
    Page<JobRun> findRunningForQueue(@Param("status") RunStatus status, Pageable pageable);

    /** In-flight count for a worker, for capacity-aware selection. */
    long countByOwnerWorkerIdAndStatus(Long ownerWorkerId, RunStatus status);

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
    @Query("""
            select r from JobRun r
            join fetch r.job
            left join fetch r.ownerWorker
            where r.id = :id
            """)
    Optional<JobRun> findRunWithJob(Long id);

    /**
     * Trend buckets for monitoring within a bounded window: completion-hour key
     * (YYYY-MM-DDTHH), success/failure/cancelled counts. Only completed runs in
     * [start, end] are counted.
     */
    @Query("""
            select function('to_char', r.completedAt, 'YYYY-MM-DD"T"HH24'),
                   sum(case when r.status = 'SUCCEEDED' then 1 else 0 end),
                   sum(case when r.status = 'FAILED' then 1 else 0 end),
                   sum(case when r.status = 'CANCELLED' then 1 else 0 end)
            from JobRun r
            where r.completedAt is not null
              and r.completedAt >= :start
              and r.completedAt <= :end
            group by function('to_char', r.completedAt, 'YYYY-MM-DD"T"HH24')
            order by function('to_char', r.completedAt, 'YYYY-MM-DD"T"HH24') asc
            """)
    List<Object[]> findTrendBuckets(@Param("start") LocalDateTime start,
                                    @Param("end") LocalDateTime end);

    /** Job health summary: jobId, jobName, executionCount, successCount, failureCount,
     *  averageDurationMs, longRunningCount. */
    @Query("""
            select r.job.id, j.name, count(r),
                   sum(case when r.status = 'SUCCEEDED' then 1 else 0 end),
                   sum(case when r.status = 'FAILED' then 1 else 0 end),
                   avg(r.durationMs),
                   count(case when r.durationMs > 300000 then 1 else 0 end)
            from JobRun r join r.job j
            where r.completedAt is not null
            group by r.job.id, j.name
            """)
    List<Object[]> jobHealthSummary();

    /** RUNNING runs that started before {@code cutoff} (threshold applied by caller). */
    @Query("""
            select r from JobRun r
            where r.status = 'RUNNING'
              and r.startedAt is not null
              and r.startedAt < :cutoff
            order by r.startedAt asc
            """)
    List<JobRun> findLongRunningRuns(@Param("cutoff") LocalDateTime cutoff);


}
