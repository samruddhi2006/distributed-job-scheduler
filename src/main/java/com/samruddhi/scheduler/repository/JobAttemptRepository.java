package com.samruddhi.scheduler.repository;

import com.samruddhi.scheduler.entity.AttemptStatus;
import com.samruddhi.scheduler.entity.JobAttempt;
import com.samruddhi.scheduler.entity.RetryDecision;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface JobAttemptRepository extends JpaRepository<JobAttempt, Long>,
        org.springframework.data.jpa.repository.JpaSpecificationExecutor<JobAttempt> {

    List<JobAttempt> findByRunIdOrderByAttemptNumberAsc(Long runId);

    List<JobAttempt> findByRunIdInOrderByRunIdAscAttemptNumberAsc(Collection<Long> runIds);

    Optional<JobAttempt> findByRunIdAndAttemptNumber(Long runId, Integer attemptNumber);

    long countByStatus(AttemptStatus status);

    long countByRetryDecision(RetryDecision retryDecision);

    long countByLeaseExpiredTrue();

    @Query("""
            select a.failureCategory, count(a) from JobAttempt a
            where a.failureCategory is not null
            group by a.failureCategory
            """)
    List<Object[]> countGroupedByFailureCategory();
}
