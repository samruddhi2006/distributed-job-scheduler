package com.samruddhi.scheduler.repository;

import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerLiveness;
import com.samruddhi.scheduler.entity.WorkerStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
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

    List<Worker> findByEnabledTrueAndDrainingFalseAndLiveness(WorkerLiveness liveness);

    /**
     * Row-locked read for atomic assignment capacity/eligibility checks.
     * Serializes concurrent claims for the same worker.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from Worker w where w.id = :id")
    Optional<Worker> findByIdForUpdate(Long id);



}