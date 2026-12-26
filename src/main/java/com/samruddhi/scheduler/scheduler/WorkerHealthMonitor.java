package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerLiveness;
import com.samruddhi.scheduler.repository.WorkerRepository;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Healthy-worker monitor. Heartbeat expiry is a liveness signal only:
 * ACTIVE/INACTIVE are derived from enabled + draining + liveness, while safe
 * lease recovery stays with the reconciler and fencing. ShedLock-guarded so
 * multiple scheduler instances do not flap worker state concurrently.
 */
@Component
@Profile("scheduler")
public class WorkerHealthMonitor {

    private static final Logger log = LoggerFactory.getLogger(WorkerHealthMonitor.class);

    private final WorkerRepository workerRepository;
    private final long timeoutSeconds;
    private final long offlineTimeoutSeconds;

    public WorkerHealthMonitor(WorkerRepository workerRepository,
                               @Value("${worker.heartbeat.timeout-seconds:90}") long timeoutSeconds,
                               @Value("${worker.heartbeat.offline-timeout-seconds:300}") long offlineTimeoutSeconds) {
        if (timeoutSeconds <= 0) {
            throw new IllegalArgumentException("worker.heartbeat.timeout-seconds must be > 0");
        }
        if (offlineTimeoutSeconds < timeoutSeconds) {
            throw new IllegalArgumentException(
                    "worker.heartbeat.offline-timeout-seconds must be >= timeout-seconds");
        }
        this.workerRepository = workerRepository;
        this.timeoutSeconds = timeoutSeconds;
        this.offlineTimeoutSeconds = offlineTimeoutSeconds;
    }

    @Scheduled(fixedDelayString = "${scheduler.health-monitor-ms:30000}")
    @SchedulerLock(name = "workerHealthMonitor", lockAtMostFor = "50s", lockAtLeastFor = "5s")
    @Transactional
    public void checkHealth() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime staleThreshold = now.minusSeconds(timeoutSeconds);
        LocalDateTime offlineThreshold = now.minusSeconds(offlineTimeoutSeconds);
        List<Worker> stale = workerRepository.findByLastHeartbeatBefore(staleThreshold);
        int demoted = 0;
        for (Worker w : stale) {
            if (!w.isEnabled()) continue;

            WorkerLiveness target = (w.getLastHeartbeat() == null
                    || w.getLastHeartbeat().isBefore(offlineThreshold))
                    ? WorkerLiveness.OFFLINE
                    : WorkerLiveness.STALE;
            if (!shouldWorsen(w.getLiveness(), target)) continue;

            w.setLiveness(target);
            w.refreshStatus();
            workerRepository.save(w);
            demoted++;
            log.warn("Worker {} liveness {} (heartbeat age {}s, status={})",
                    w.getWorkerName(), target,
                    w.getLastHeartbeat() == null ? "unknown"
                            : java.time.Duration.between(w.getLastHeartbeat(), now).getSeconds(),
                    w.getStatus());
        }
        if (demoted > 0) log.info("Health monitor: {} worker(s) demoted", demoted);
        else log.debug("Health monitor: all enabled workers fresh");
    }

    static boolean shouldWorsen(WorkerLiveness current, WorkerLiveness target) {
        return severity(target) > severity(current);
    }

    private static int severity(WorkerLiveness liveness) {
        if (liveness == null || liveness == WorkerLiveness.UNKNOWN) return 0;
        return switch (liveness) {
            case ONLINE -> 0;
            case STALE -> 1;
            case OFFLINE -> 2;
            default -> 0;
        };
    }
}
