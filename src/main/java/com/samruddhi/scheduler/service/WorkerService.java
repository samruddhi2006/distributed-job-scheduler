 package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.CreateWorkerRequest;
import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerStatus;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.repository.WorkerRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class WorkerService {


    private final WorkerRepository workerRepository;


    public WorkerService(WorkerRepository workerRepository) {

        this.workerRepository = workerRepository;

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


        return mapToResponse(savedWorker);

    }

    /**
     * Update worker heartbeat.
     *
     * Called periodically by worker nodes.
     */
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

        return workerRepository.findAll()
                .stream()
                .filter(worker ->
                        worker.getStatus()
                                == WorkerStatus.ACTIVE
                )
                .map(this::mapToResponse)
                .toList();

    }

    /**
     * Internal use only.
     * Returns active worker entities for job dispatching.
     */
    public List<Worker> getActiveWorkerEntities() {

        return workerRepository.findAll()
                .stream()
                .filter(worker ->
                        worker.getStatus()
                                == WorkerStatus.ACTIVE
                )
                .toList();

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
