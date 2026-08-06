package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.WorkerResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;


@Service
public class WorkerSelectionService {


    private static final Logger log =
            LoggerFactory.getLogger(
                    WorkerSelectionService.class
            );


    private final WorkerService workerService;


    private final AtomicInteger counter =
            new AtomicInteger(0);



    public WorkerSelectionService(
            WorkerService workerService
    ) {

        this.workerService = workerService;

    }



    public WorkerResponse selectWorker() {


        List<WorkerResponse> workers =
                workerService.getActiveWorkers();



        if (workers.isEmpty()) {

            throw new IllegalStateException(
                    "No active workers available"
            );

        }



        int index =
                Math.abs(
                        counter.getAndIncrement()
                )
                        % workers.size();



        WorkerResponse selectedWorker =
                workers.get(index);



        log.info(
                "Selected worker {} for execution",
                selectedWorker.getWorkerName()
        );


        return selectedWorker;

    }

}