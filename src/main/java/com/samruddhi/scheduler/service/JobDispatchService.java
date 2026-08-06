package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.Worker;
import org.springframework.stereotype.Service;


@Service
public class JobDispatchService {


    private final JobExecutionOrchestrator jobExecutionOrchestrator;

    private final WorkerService workerService;


    public JobDispatchService(
            JobExecutionOrchestrator jobExecutionOrchestrator,
            WorkerService workerService
    ) {

        this.jobExecutionOrchestrator = jobExecutionOrchestrator;
        this.workerService = workerService;

    }



    public void dispatch(
            Job job,
            WorkerResponse workerResponse
    ) {


        Worker worker =
                workerService.getWorkerEntityById(
                        workerResponse.getId()
                );


        jobExecutionOrchestrator.execute(
                job,
                worker
        );

    }

}