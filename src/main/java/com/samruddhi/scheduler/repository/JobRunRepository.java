package com.samruddhi.scheduler.repository;

import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.RunStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface JobRunRepository extends JpaRepository<JobRun, Long> {

    Optional<JobRun> findByJobIdAndOccurrenceKey(Long jobId, String occurrenceKey);

    List<JobRun> findByStatusAndNextAttemptAtBefore(RunStatus status, LocalDateTime time);

    List<JobRun> findByJobId(Long jobId);

    boolean existsByJobIdAndStatusIn(Long jobId, List<RunStatus> statuses);

    @Query(value = """
            SELECT * FROM job_run
            WHERE status = 'QUEUED' AND (next_attempt_at IS NULL OR next_attempt_at <= :now)
            ORDER BY next_attempt_at NULLS FIRST, id
            FOR UPDATE SKIP LOCKED LIMIT :limit
            """, nativeQuery = true)
    List<JobRun> findDueRunsForUpdate(LocalDateTime now, int limit);

    @Query("""
            UPDATE JobRun r SET r.status = 'RUNNING', r.ownerWorker.id = :workerId,
              r.leaseToken = :token, r.fencing = r.fencing + 1,
              r.leaseExpiresAt = :leaseExpiry, r.attemptCount = r.attemptCount + 1
            WHERE r.id = :id AND r.status = 'QUEUED'
            """)
    @org.springframework.data.jpa.repository.Modifying
    int claimRun(Long id, Long workerId, UUID token, LocalDateTime leaseExpiry);
}
