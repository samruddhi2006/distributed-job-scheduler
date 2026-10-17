package com.samruddhi.scheduler.repository;

import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;


@Repository
public interface WorkerRepository extends JpaRepository<Worker, Long>,
        org.springframework.data.jpa.repository.JpaSpecificationExecutor<Worker> {

    Optional<Worker> findByWorkerName(String workerName);

    List<Worker> findByStatus(WorkerStatus status);

    List<Worker> findByLastHeartbeatBefore(java.time.LocalDateTime time);

    long countByStatus(WorkerStatus status);



}