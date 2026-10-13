package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.WorkerResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class WorkerSelectionService {

    private static final Logger log =
            LoggerFactory.getLogger(
                    WorkerSelectionService.class
            );

    private final WorkerService workerService;
    private final long heartbeatTimeoutSeconds;

    private final AtomicInteger counter =
            new AtomicInteger(0);

    public WorkerSelectionService(
            WorkerService workerService,
            @Value("${worker.heartbeat.timeout-seconds:90}") long heartbeatTimeoutSeconds
    ) {

        this.workerService = workerService;
        this.heartbeatTimeoutSeconds = heartbeatTimeoutSeconds;

    }

    public WorkerResponse selectWorker() {
        return selectWorker(null);
    }

    /**
     * Failover-aware selection: skips stale-heartbeat workers and optionally
     * excludes the just-failed worker so retries land elsewhere.
     */
    public WorkerResponse selectWorker(Long excludeWorkerId) {

        LocalDateTime threshold = LocalDateTime.now().minusSeconds(heartbeatTimeoutSeconds);
        List<WorkerResponse> workers =
                workerService.getActiveWorkers().stream()
                        .filter(w -> w.getLastHeartbeat() == null || !w.getLastHeartbeat().isBefore(threshold))
                        .filter(w -> excludeWorkerId == null || !excludeWorkerId.equals(w.getId()))
                        .toList();

        // Fall back to any ACTIVE worker if freshness filter empties the pool
        // (avoids total stall during monitor lag), preferring fresh ones first.
        if (workers.isEmpty()) {
            List<WorkerResponse> allActive = workerService.getActiveWorkers().stream()
                    .filter(w -> excludeWorkerId == null || !excludeWorkerId.equals(w.getId()))
                    .toList();
            if (allActive.isEmpty()) {
                throw new IllegalStateException(
                        "No active workers available"
                );
            }
            log.warn("All ACTIVE workers have stale heartbeats; selecting least-stale fallback");
            workers = allActive;
        }

        int index =
                Math.floorMod(
                        counter.getAndIncrement(),
                        workers.size());

        WorkerResponse selectedWorker =
                workers.get(index);

        log.info(
                "Selected worker {} for execution",
                selectedWorker.getWorkerName()
        );

        return selectedWorker;

    }

}
