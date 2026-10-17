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
        return registerWorkerDetailed(request).response();
    }

    /** Upsert with creation flag so the API can return 201 vs 200 honestly. */
    @Transactional
    public Registration registerWorkerDetailed(CreateWorkerRequest request) {

        boolean created = workerRepository.findByWorkerName(request.getWorkerName()).isEmpty();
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


        audit.audit("worker.register", "worker", savedWorker.getId(),
                savedWorker.getWorkerName() + " " + savedWorker.getHost() + ":" + savedWorker.getPort());

        return new Registration(mapToResponse(savedWorker), created);

    }

    public record Registration(WorkerResponse response, boolean created) {}

    /**
     * Update worker heartbeat.
     *
     * Called periodically by worker nodes. Revives ACTIVE/INACTIVE workers but
     * never an explicitly deregistered (OFFLINE) worker: resurrection after an
     * administrative deregister must be a deliberate re-register, not a stale
     * process still emitting heartbeats.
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

        if (worker.getStatus() == WorkerStatus.OFFLINE) {
            return mapToResponse(worker);
        }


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
     * Server-paginated worker listing (stable id order). The fleet is small,
     * but the contract is uniformly paged so the UI never assumes bounded
     * tables. Active-only selection still uses {@link #getActiveWorkers()}.
     */
    public com.samruddhi.scheduler.dto.PaginatedResponse<WorkerResponse> listWorkers(
            WorkerStatus status, String search, int page, int size) {
        if (page < 0) throw new IllegalArgumentException("page must be >= 0");
        if (size < 1 || size > 100) throw new IllegalArgumentException("size must be 1..100");
        String needle = search == null || search.isBlank() ? null : search.strip().toLowerCase();
        org.springframework.data.jpa.domain.Specification<Worker> spec = (root, query, cb) -> {
            var predicates = new java.util.ArrayList<jakarta.persistence.criteria.Predicate>();
            if (status != null) predicates.add(cb.equal(root.get("status"), status));
            if (needle != null) predicates.add(
                    cb.like(cb.lower(root.get("workerName")), "%" + needle.replace("%", "\\%") + "%"));
            return cb.and(predicates.toArray(new jakarta.persistence.criteria.Predicate[0]));
        };
        var result = workerRepository.findAll(spec,
                org.springframework.data.domain.PageRequest.of(page, size,
                        org.springframework.data.domain.Sort.by(
                                org.springframework.data.domain.Sort.Direction.ASC, "id")));
        return com.samruddhi.scheduler.dto.PaginatedResponse.<WorkerResponse>builder()
                .items(result.getContent().stream().map(this::mapToResponse).toList())
                .page(page).size(size)
                .totalElements(result.getTotalElements()).totalPages(result.getTotalPages())
                .build();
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
        audit.audit("worker.deregister", "worker", worker.getId(), worker.getWorkerName());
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
