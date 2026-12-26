package com.samruddhi.scheduler.repository;

import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.ScheduleType;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface JobRepository extends JpaRepository<Job, Long>,
        org.springframework.data.jpa.repository.JpaSpecificationExecutor<Job> {

    List<Job> findByStatus(JobStatus status);

    Page<Job> findByStatus(JobStatus status, Pageable pageable);

    /**
     * Due recurring jobs selected through {@code idx_jobs_due_schedule}:
     * ACTIVE CRON/INTERVAL rows whose next fire time is unknown or due.
     * ONCE jobs are excluded (their single run is driven by the run queue).
     */
    @Query("select j from Job j where j.status = :status"
            + " and j.scheduleType in :types"
            + " and (j.nextRunAt is null or j.nextRunAt <= :now)")
    Page<Job> findDueSchedulingCandidates(@Param("status") JobStatus status,
                                          @Param("types") Collection<ScheduleType> types,
                                          @Param("now") LocalDateTime now,
                                          Pageable pageable);



    long countByStatus(JobStatus status);

    /** Row-locked read for scheduling-cursor advancement (correction 3). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from Job j where j.id = :id")
    Optional<Job> findByIdForUpdate(Long id);
}
