package com.samruddhi.scheduler.repository;

import com.samruddhi.scheduler.entity.JobAttempt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface JobAttemptRepository extends JpaRepository<JobAttempt, Long>,
        org.springframework.data.jpa.repository.JpaSpecificationExecutor<JobAttempt> {

    List<JobAttempt> findByRunIdOrderByAttemptNumberAsc(Long runId);

    Optional<JobAttempt> findByRunIdAndAttemptNumber(Long runId, Integer attemptNumber);
}
