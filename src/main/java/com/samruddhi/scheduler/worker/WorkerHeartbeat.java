package com.samruddhi.scheduler.worker;

import com.samruddhi.scheduler.dto.CreateWorkerRequest;
import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.service.WorkerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.Profile;

@Component
@Profile("worker")
public class WorkerHeartbeat {

    private static final Logger log =
            LoggerFactory.getLogger(WorkerHeartbeat.class);

    private final WorkerService workerService;

    private WorkerResponse worker;

    @Value("${worker.name}")
    private String workerName;

    @Value("${worker.host}")
    private String workerHost;

    @Value("${worker.port}")
    private int workerPort;

    @Value("${worker.capabilities:}")
    private String workerCapabilities;

    @Value("${worker.software-version:}")
    private String workerSoftwareVersion;

    @Value("${worker.max-concurrency:0}")
    private int workerMaxConcurrency;

    public WorkerHeartbeat(
            WorkerService workerService
    ) {
        this.workerService = workerService;
    }

    /**
     * Register as soon as the application is ready instead of waiting up to a
     * full heartbeat interval for the first scheduled tick. Failure is logged,
     * never fatal: the scheduled heartbeat keeps retrying registration.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void registerOnStartup() {
        try {
            sendHeartbeat();
        } catch (Exception e) {
            log.warn("Startup worker registration failed (will retry on heartbeat): {}", e.toString());
        }
    }

    @Scheduled(fixedDelayString = "${worker.heartbeat.interval-ms:30000}")
    public synchronized void sendHeartbeat() {

        if (worker == null) {

            CreateWorkerRequest request =
                    new CreateWorkerRequest();

            request.setWorkerName(workerName);
            request.setHost(workerHost);
            request.setPort(workerPort);
            request.setCapabilities(workerCapabilities);
            request.setSoftwareVersion(workerSoftwareVersion);
            request.setMaxConcurrency(workerMaxConcurrency > 0 ? workerMaxConcurrency : null);

            worker =
                    workerService.registerWorker(request);

            log.info(
                    "Worker registered: {}",
                    worker.getWorkerName()
            );

        } else {

            worker =
                    workerService.updateHeartbeat(
                            worker.getId()
                    );

            log.debug(
                    "Heartbeat sent for worker {}",
                    worker.getWorkerName()
            );
        }
    }

    /**
     * Graceful shutdown: best-effort mark the worker DRAINING so the scheduler
     * stops selecting it while in-flight HTTP requests drain (server.shutdown
     * is graceful). Failures are logged, never thrown, so shutdown is not
     * blocked by a DB hiccup; the reconciler still recovers any stranded lease.
     */
    @jakarta.annotation.PreDestroy
    public void drainOnShutdown() {
        if (worker == null || worker.getId() == null) return;
        try {
            workerService.drainWorker(worker.getId());
            log.info("Worker {} marked DRAINING on shutdown", worker.getWorkerName());
        } catch (Exception e) {
            log.warn("Could not drain worker {} on shutdown: {}", worker.getWorkerName(), e.toString());
        }
    }
}