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
public interface JobRunRepository extends JpaRepository<JobRun, Long> {

    Optional<JobRun> findByJobIdAndOccurrenceKey(Long jobId, String occurrenceKey);

    Optional<JobRun> findByIdempotencyKey(String idempotencyKey);

    long countByStatus(RunStatus status);

    List<JobRun> findByStatusAndNextAttemptAtBefore(RunStatus status, LocalDateTime time);

    List<JobRun> findByStatusAndLeaseExpiresAtBefore(RunStatus status, LocalDateTime time);

    List<JobRun> findByJobId(Long jobId);

    boolean existsByJobIdAndStatusIn(Long jobId, List<RunStatus> statuses);

    boolean existsByJobIdAndStatusInAndIdNot(Long jobId, List<RunStatus> statuses, Long id);

    @Query(value = """
            SELECT * FROM job_run
            WHERE status = 'QUEUED' AND (next_attempt_at IS NULL OR next_attempt_at <= :now)
            ORDER BY next_attempt_at NULLS FIRST, id
            FOR UPDATE SKIP LOCKED LIMIT :limit
            """, nativeQuery = true)
    List<JobRun> findDueRunsForUpdate(LocalDateTime now, int limit);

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

    /** Paged ops history with optional filters; all filters nullable. */
    @Query("""
            select r from JobRun r
            where (:status is null or r.status = :status)
              and (:jobId is null or r.job.id = :jobId)
              and (:workerId is null or r.ownerWorker.id = :workerId)
              and (:from is null or r.createdAt >= :from)
              and (:to is null or r.createdAt <= :to)
            """)
    Page<JobRun> search(@Param("status") RunStatus status, @Param("jobId") Long jobId,
                        @Param("workerId") Long workerId, @Param("from") LocalDateTime from,
                        @Param("to") LocalDateTime to, Pageable pageable);
}
