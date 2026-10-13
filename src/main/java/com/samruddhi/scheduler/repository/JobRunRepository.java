package com.samruddhi.scheduler.repository;

import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.RunStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface JobRunRepository extends JpaRepository<JobRun, Long> {

    Optional<JobRun> findByJobIdAndOccurrenceKey(Long jobId, String occurrenceKey);

    List<JobRun> findByStatusAndNextAttemptAtBefore(RunStatus status, LocalDateTime time);

    List<JobRun> findByStatusAndLeaseExpiresAtBefore(RunStatus status, LocalDateTime time);

    List<JobRun> findByJobId(Long jobId);

    boolean existsByJobIdAndStatusIn(Long jobId, List<RunStatus> statuses);

    @Query(value = """
            SELECT * FROM job_run
            WHERE status = 'QUEUED' AND (next_attempt_at IS NULL OR next_attempt_at <= :now)
            ORDER BY next_attempt_at NULLS FIRST, id
            FOR UPDATE SKIP LOCKED LIMIT :limit
            """, nativeQuery = true)
    List<JobRun> findDueRunsForUpdate(LocalDateTime now, int limit);
}
