package com.samruddhi.scheduler.worker;

import com.samruddhi.scheduler.dto.CreateWorkerRequest;
import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.service.WorkerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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

    public WorkerHeartbeat(
            WorkerService workerService
    ) {
        this.workerService = workerService;
    }

    @Scheduled(fixedDelayString = "${worker.heartbeat.interval-ms:30000}")
    public void sendHeartbeat() {

        if (worker == null) {

            CreateWorkerRequest request =
                    new CreateWorkerRequest();

            request.setWorkerName(workerName);
            request.setHost(workerHost);
            request.setPort(workerPort);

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
}