package com.samruddhi.scheduler.repository;

import com.samruddhi.scheduler.entity.JobExecution;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface JobExecutionRepository extends JpaRepository<JobExecution, Long> {

    Page<JobExecution> findByJobId(Long jobId, Pageable pageable);

    boolean existsByJobId(Long jobId);

}