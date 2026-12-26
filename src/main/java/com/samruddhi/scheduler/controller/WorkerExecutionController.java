package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.WorkerJobExecutionRequest;
import com.samruddhi.scheduler.dto.WorkerJobExecutionResponse;
import com.samruddhi.scheduler.service.WorkerExecutionService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("worker")
@RequestMapping("/worker/executions")
@SecurityRequirements(@SecurityRequirement(name = "workerToken"))
public class WorkerExecutionController {

    private static final Logger log =
            LoggerFactory.getLogger(WorkerExecutionController.class);

    private final WorkerExecutionService workerExecutionService;

    public WorkerExecutionController(
            WorkerExecutionService workerExecutionService
    ) {
        this.workerExecutionService = workerExecutionService;
    }

    @PostMapping
    public ResponseEntity<WorkerJobExecutionResponse> executeJob(
            @RequestBody WorkerJobExecutionRequest request
    ) {

        log.info(
                "Received job execution request. jobId={}, executionId={}",
                request.getJobId(),
                request.getExecutionId()
        );

        WorkerJobExecutionResponse response =
                workerExecutionService.execute(request);

        return ResponseEntity.ok(response);
    }
}

