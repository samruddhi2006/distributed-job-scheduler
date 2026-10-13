 package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.CreateWorkerRequest;
import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerStatus;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.repository.WorkerRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class WorkerService {


    private final WorkerRepository workerRepository;
    private final AuditService audit;


    public WorkerService(WorkerRepository workerRepository, AuditService audit) {

        this.workerRepository = workerRepository;
        this.audit = audit;

    }

    /**
     * Register a worker.
     *
     * If worker already exists:
     * - update host
     * - update port
     * - refresh heartbeat
     * - mark ACTIVE
     *
     * If worker is new:
     * - create worker record
     */
    @Transactional
    public WorkerResponse registerWorker(
            CreateWorkerRequest request
    ) {


        Worker worker =
                workerRepository.findByWorkerName(
                                request.getWorkerName()
                        )
                        .orElse(
                                Worker.builder()
                                        .workerName(
                                                request.getWorkerName()
                                        )
                                        .host(
                                                request.getHost()
                                        )
                                        .port(
                                                request.getPort()
                                        )
                                        .status(
                                                WorkerStatus.ACTIVE
                                        )
                                        .build()
                        );


        worker.setHost(
                request.getHost()
        );


        worker.setPort(
                request.getPort()
        );


        worker.setStatus(
                WorkerStatus.ACTIVE
        );


        worker.setLastHeartbeat(
                LocalDateTime.now()
        );


        Worker savedWorker =
                workerRepository.save(worker);


        audit.audit("worker.register", "worker=" + savedWorker.getWorkerName()
                + " " + savedWorker.getHost() + ":" + savedWorker.getPort());

        return mapToResponse(savedWorker);

    }

    /**
     * Update worker heartbeat.
     *
     * Called periodically by worker nodes.
     */
    @Transactional
    public WorkerResponse updateHeartbeat(
            Long workerId
    ) {


        Worker worker =
                workerRepository.findById(workerId)
                        .orElseThrow(() ->
                                new ResourceNotFoundException(
                                        "Worker not found with id "
                                                + workerId
                                )
                        );


        worker.setLastHeartbeat(
                LocalDateTime.now()
        );


        worker.setStatus(
                WorkerStatus.ACTIVE
        );


        Worker updatedWorker =
                workerRepository.save(worker);


        return mapToResponse(updatedWorker);

    }

    /**
     * Return all registered workers.
     */
    public List<WorkerResponse> getAllWorkers() {

        return workerRepository.findAll()
                .stream()
                .map(this::mapToResponse)
                .toList();

    }

    /**
     * Return only active workers.
     */
    public List<WorkerResponse> getActiveWorkers() {

        return workerRepository.findByStatus(WorkerStatus.ACTIVE)
                .stream()
                .map(this::mapToResponse)
                .toList();

    }

    /**
     * Internal use only.
     * Returns active worker entities for job dispatching.
     */
    public List<Worker> getActiveWorkerEntities() {

        return workerRepository.findByStatus(WorkerStatus.ACTIVE);

    }

    /**
     * Find worker by id.
     */
    public WorkerResponse getWorkerById(
            Long id
    ) {


        Worker worker =
                workerRepository.findById(id)
                        .orElseThrow(() ->
                                new ResourceNotFoundException(
                                        "Worker not found with id "
                                                + id
                                )
                        );


        return mapToResponse(worker);

    }

    /**
     * Internal service use.
     * Returns Worker entity for internal processing.
     */
    public Worker getWorkerEntityById(Long id) {

        return workerRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Worker not found with id " + id
                        )
                );
    }

    /**
     * Deregisters a worker (OFFLINE). Stops future dispatch; in-flight leases
     * expire via the reconciler rather than being force-killed.
     */
    @Transactional
    public WorkerResponse deregisterWorker(Long id) {
        Worker worker = workerRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Worker not found with id " + id));
        worker.setStatus(WorkerStatus.OFFLINE);
        audit.audit("worker.deregister", "worker=" + worker.getWorkerName());
        return mapToResponse(workerRepository.save(worker));
    }

    private WorkerResponse mapToResponse(
            Worker worker
    ) {

        return WorkerResponse.builder()
                .id(worker.getId())
                .workerName(worker.getWorkerName())
                .host(worker.getHost())
                .port(worker.getPort())
                .status(worker.getStatus())
                .lastHeartbeat(worker.getLastHeartbeat())
                .createdAt(worker.getCreatedAt())
                .updatedAt(worker.getUpdatedAt())
                .build();

    }

}
