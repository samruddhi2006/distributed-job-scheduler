package com.samruddhi.scheduler.worker;

import com.samruddhi.scheduler.dto.CreateWorkerRequest;
import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.service.WorkerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;


@Component
public class WorkerHeartbeat {


    private static final Logger log =
            LoggerFactory.getLogger(
                    WorkerHeartbeat.class
            );


    private final WorkerService workerService;


    private WorkerResponse worker;


    public WorkerHeartbeat(
            WorkerService workerService
    ) {

        this.workerService = workerService;

    }



    @Scheduled(fixedDelay = 30000)
    public void sendHeartbeat() {


        if (worker == null) {

            CreateWorkerRequest request = new CreateWorkerRequest();

            request.setWorkerName("worker-1");
            request.setHost("localhost");
            request.setPort(8081);


            worker =
                    workerService.registerWorker(
                            request
                    );

            worker =
                    workerService.registerWorker(
                            request
                    );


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