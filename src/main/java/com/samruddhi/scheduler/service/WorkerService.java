 package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.CreateWorkerRequest;
import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerLiveness;
import com.samruddhi.scheduler.entity.WorkerStatus;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.repository.WorkerRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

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
        String workerName = requireNonBlank(request.getWorkerName(), "workerName");
        String host = requireNonBlank(request.getHost(), "host");
        Integer port = request.getPort();
        if (port == null || port < 1 || port > 65535) {
            throw new IllegalArgumentException("port must be between 1 and 65535");
        }

        Optional<Worker> existing = workerRepository.findByWorkerName(workerName);
        boolean created = existing.isEmpty();
        Worker worker = existing.orElseGet(() -> Worker.builder()
                .workerName(workerName)
                .host(host)
                .port(port)
                .build());

        worker.setHost(host);
        worker.setPort(port);

        // Advertised metadata refreshed only when supplied, so a heartbeat-only
        // re-registration never wipes capabilities/version set earlier.
        if (request.getCapabilities() != null) {
            worker.setCapabilities(normalizeCapabilities(request.getCapabilities()));
        }
        if (request.getSoftwareVersion() != null) {
            String version = request.getSoftwareVersion().strip();
            worker.setSoftwareVersion(version.isEmpty() ? null : version);
        }
        if (request.getMaxConcurrency() != null) {
            if (request.getMaxConcurrency() < 0) {
                throw new IllegalArgumentException("maxConcurrency must be >= 0");
            }
            worker.setMaxConcurrency(request.getMaxConcurrency() > 0 ? request.getMaxConcurrency() : null);
        }

        // Deliberate re-registration re-enables a disabled/draining/offline worker.
        worker.setEnabled(true);
        worker.setDraining(false);
        worker.setLiveness(WorkerLiveness.ONLINE);
        worker.refreshStatus();
        worker.setLastHeartbeat(LocalDateTime.now());

        Worker savedWorker = workerRepository.save(worker);

        audit.audit("worker.register", "worker", savedWorker.getId(),
                savedWorker.getWorkerName() + " " + savedWorker.getHost() + ":" + savedWorker.getPort());

        return new Registration(mapToResponse(savedWorker), created);
    }

    public record Registration(WorkerResponse response, boolean created) {}

    /**
     * Validate and normalize advertised capabilities to a canonical CSV of
     * known executor types. Blank means "all types" and is stored as null.
     */
    static String normalizeCapabilities(String raw) {
        if (raw == null || raw.isBlank()) return null;
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String part : raw.split(",")) {
            String token = part.strip().toUpperCase(Locale.ROOT);
            if (token.isEmpty()) continue;
            try {
                JobType.valueOf(token);
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException(
                        "Unsupported worker capability '" + part.strip()
                                + "' (allowed: API, SCRIPT, DATABASE)");
            }
            normalized.add(token);
        }
        return normalized.isEmpty() ? null : String.join(",", normalized);
    }

    private static String requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.strip();
    }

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

        if (!worker.isEnabled() || worker.getStatus() == WorkerStatus.OFFLINE
                || worker.getLiveness() == WorkerLiveness.OFFLINE) {
            return mapToResponse(worker);
        }

        worker.setLastHeartbeat(LocalDateTime.now());
        worker.setLiveness(WorkerLiveness.ONLINE);

        // A heartbeat proves liveness, not willingness to take work: DRAINING
        // stays DRAINING through refreshStatus().
        worker.refreshStatus();

        Worker updatedWorker = workerRepository.save(worker);

        return mapToResponse(updatedWorker);

    }

    /**
     * Drains a worker: stop selecting it for new leases while it finishes
     * in-flight runs. Reversible by {@link #enableWorker(Long)} or re-registration.
     */
    @Transactional
    public WorkerResponse drainWorker(Long id) {
        Worker worker = workerRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Worker not found with id " + id));
        worker.setDraining(true);
        worker.refreshStatus();
        audit.audit("worker.drain", "worker", worker.getId(), worker.getWorkerName());
        return mapToResponse(workerRepository.save(worker));
    }

    /**
     * Enable/activate a worker and clear draining. A previously disabled worker
     * stays INACTIVE until a fresh heartbeat proves liveness.
     */
    @Transactional
    public WorkerResponse enableWorker(Long id) {
        Worker worker = workerRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Worker not found with id " + id));
        worker.setEnabled(true);
        worker.setDraining(false);
        if (worker.getLiveness() == WorkerLiveness.OFFLINE) {
            // Admin enable un-sticks a disabled/long-offline worker; it remains
            // INACTIVE until the next heartbeat proves liveness.
            worker.setLiveness(WorkerLiveness.UNKNOWN);
        }
        worker.refreshStatus();
        audit.audit("worker.enable", "worker", worker.getId(), worker.getWorkerName());
        return mapToResponse(workerRepository.save(worker));
    }

    /**
     * Disable a worker (sticky OFFLINE). In-flight leases expire via the
     * reconciler; explicit enable or deliberate re-registration resumes work.
     */
    @Transactional
    public WorkerResponse disableWorker(Long id) {
        return markDisabled(id, "worker.disable");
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

        return workerRepository.findByEnabledTrueAndDrainingFalseAndLiveness(WorkerLiveness.ONLINE)
                .stream()
                .filter(worker -> worker.getStatus() == WorkerStatus.ACTIVE)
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
        return markDisabled(id, "worker.deregister");
    }

    private WorkerResponse markDisabled(Long id, String action) {
        Worker worker = workerRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Worker not found with id " + id));
        worker.setEnabled(false);
        worker.setDraining(false);
        worker.setLiveness(WorkerLiveness.OFFLINE);
        worker.refreshStatus();
        audit.audit(action, "worker", worker.getId(), worker.getWorkerName());
        return mapToResponse(workerRepository.save(worker));
    }

    private WorkerResponse mapToResponse(
            Worker worker
    ) {
        Long heartbeatAgeSeconds = worker.getLastHeartbeat() == null ? null
                : Math.max(0, Duration.between(worker.getLastHeartbeat(), LocalDateTime.now()).getSeconds());

        return WorkerResponse.builder()
                .id(worker.getId())
                .workerName(worker.getWorkerName())
                .host(worker.getHost())
                .port(worker.getPort())
                .status(worker.getStatus())
                .enabled(worker.isEnabled())
                .draining(worker.isDraining())
                .liveness(worker.getLiveness())
                .heartbeatAgeSeconds(heartbeatAgeSeconds)
                .lastHeartbeat(worker.getLastHeartbeat())
                .capabilities(worker.getCapabilities())
                .softwareVersion(worker.getSoftwareVersion())
                .maxConcurrency(worker.getMaxConcurrency())
                .createdAt(worker.getCreatedAt())
                .updatedAt(worker.getUpdatedAt())
                .build();

    }

}
