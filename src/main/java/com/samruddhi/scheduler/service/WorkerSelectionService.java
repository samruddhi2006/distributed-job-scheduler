package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.WorkerStatus;
import com.samruddhi.scheduler.repository.JobRunRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Selects a worker that is safe to dispatch to. All filters are hard:
 * administrative ACTIVE state, fresh heartbeat, capability compatibility and
 * free capacity. There is no stale/saturated fallback; when no candidate is
 * safe the dispatcher leaves the run QUEUED untouched.
 */
@Service
public class WorkerSelectionService {

    private static final Logger log = LoggerFactory.getLogger(WorkerSelectionService.class);

    private final WorkerService workerService;
    private final JobRunRepository runRepository;
    private final long heartbeatTimeoutSeconds;

    private final AtomicInteger counter = new AtomicInteger(0);

    public WorkerSelectionService(
            WorkerService workerService,
            JobRunRepository runRepository,
            @Value("${worker.heartbeat.timeout-seconds:90}") long heartbeatTimeoutSeconds
    ) {
        this.workerService = workerService;
        this.runRepository = runRepository;
        this.heartbeatTimeoutSeconds = heartbeatTimeoutSeconds;
    }

    public WorkerResponse selectWorker() {
        return selectWorker(null, null);
    }

    public WorkerResponse selectWorker(Long excludeWorkerId) {
        return selectWorker(null, excludeWorkerId);
    }

    /**
     * Capability-, freshness- and capacity-aware selection.
     *
     * @param type            executor type required by the run (null = any)
     * @param excludeWorkerId worker to omit (the just-failed one), nullable
     * @throws IllegalStateException when no healthy compatible worker with
     *                               free capacity exists
     */
    public WorkerResponse selectWorker(JobType type, Long excludeWorkerId) {
        LocalDateTime threshold = LocalDateTime.now().minusSeconds(heartbeatTimeoutSeconds);
        List<WorkerResponse> workers = workerService.getActiveWorkers().stream()
                .filter(w -> w.getStatus() == WorkerStatus.ACTIVE)
                .filter(w -> supportsType(w.getCapabilities(), type))
                .filter(w -> isFresh(w.getLastHeartbeat(), threshold))
                .filter(w -> excludeWorkerId == null || !excludeWorkerId.equals(w.getId()))
                .filter(this::hasCapacity)
                .toList();

        if (workers.isEmpty()) {
            log.debug("No healthy compatible worker with capacity for type {}", type);
            throw new IllegalStateException("No healthy compatible worker with capacity available");
        }

        int index = Math.floorMod(counter.getAndIncrement(), workers.size());
        WorkerResponse selectedWorker = workers.get(index);
        log.info("Selected worker {} for execution", selectedWorker.getWorkerName());
        return selectedWorker;
    }

    static boolean isFresh(LocalDateTime lastHeartbeat, LocalDateTime threshold) {
        return lastHeartbeat != null && !lastHeartbeat.isBefore(threshold);
    }

    /**
     * Capabilities are a comma-separated executor list; null/blank explicitly
     * means the worker accepts all executor types (documented compatibility
     * policy for pre-capability registrations).
     */
    public static boolean supportsType(String capabilities, JobType type) {
        if (type == null) return true;
        if (capabilities == null || capabilities.isBlank()) return true;
        for (String c : capabilities.split(",")) {
            if (c.strip().equalsIgnoreCase(type.name())) return true;
        }
        return false;
    }

    private boolean hasCapacity(WorkerResponse w) {
        Integer max = w.getMaxConcurrency();
        if (max == null || max <= 0) return true;
        long running = runRepository.countByOwnerWorkerIdAndStatus(w.getId(), RunStatus.RUNNING);
        return running < max;
    }
}
