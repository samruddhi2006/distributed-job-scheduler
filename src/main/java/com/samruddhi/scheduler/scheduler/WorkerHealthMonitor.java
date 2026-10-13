package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerStatus;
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
 * Health monitor (Phase 3). Heartbeat expiry = SUSPICION (INACTIVE), not proof
 * of stop. Lease expiry + fencing drives safe recovery (Phase 4 reconciler).
 * ShedLock-guarded so N schedulers don't flap status concurrently.
 */
@Component
@Profile("scheduler")
public class WorkerHealthMonitor {

    private static final Logger log = LoggerFactory.getLogger(WorkerHealthMonitor.class);

    private final WorkerRepository workerRepository;
    private final long timeoutSeconds;

    public WorkerHealthMonitor(WorkerRepository workerRepository,
                               @Value("${worker.heartbeat.timeout-seconds:90}") long timeoutSeconds) {
        this.workerRepository = workerRepository;
        this.timeoutSeconds = timeoutSeconds;
    }

    @Scheduled(fixedDelayString = "${scheduler.health-monitor-ms:30000}")
    @SchedulerLock(name = "workerHealthMonitor", lockAtMostFor = "50s", lockAtLeastFor = "5s")
    @Transactional
    public void checkHealth() {
        try {
            LocalDateTime threshold = LocalDateTime.now().minusSeconds(timeoutSeconds);
            List<Worker> stale = workerRepository.findByLastHeartbeatBefore(threshold);
            int marked = 0;
            for (Worker w : stale) {
                if (w.getStatus() == WorkerStatus.ACTIVE) {
                    w.setStatus(WorkerStatus.INACTIVE);
                    workerRepository.save(w);
                    marked++;
                    log.warn("Worker {} marked INACTIVE (heartbeat stale)", w.getWorkerName());
                }
            }
            if (marked > 0) log.info("Health monitor: {} worker(s) marked INACTIVE", marked);
            else log.debug("Health monitor: all workers fresh");
        } catch (Exception e) {
            log.error("Health monitor failed", e);
        }
    }
}
