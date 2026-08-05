package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.ApiResponse;
import com.samruddhi.scheduler.dto.CreateWorkerRequest;
import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.service.WorkerService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/workers")
public class WorkerController {


    private final WorkerService workerService;


    public WorkerController(WorkerService workerService) {
        this.workerService = workerService;
    }


    @PostMapping
    public ResponseEntity<ApiResponse<WorkerResponse>> registerWorker(
            @Valid @RequestBody CreateWorkerRequest request) {


        ApiResponse<WorkerResponse> response =
                ApiResponse.<WorkerResponse>builder()
                        .success(true)
                        .message("Worker registered successfully")
                        .data(workerService.registerWorker(request))
                        .timestamp(LocalDateTime.now())
                        .build();


        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }



    @GetMapping
    public ResponseEntity<ApiResponse<List<WorkerResponse>>> getAllWorkers() {


        ApiResponse<List<WorkerResponse>> response =
                ApiResponse.<List<WorkerResponse>>builder()
                        .success(true)
                        .message("Workers fetched successfully")
                        .data(workerService.getAllWorkers())
                        .timestamp(LocalDateTime.now())
                        .build();


        return ResponseEntity.ok(response);
    }



    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<WorkerResponse>> getWorkerById(
            @PathVariable Long id) {


        ApiResponse<WorkerResponse> response =
                ApiResponse.<WorkerResponse>builder()
                        .success(true)
                        .message("Worker fetched successfully")
                        .data(workerService.getWorkerById(id))
                        .timestamp(LocalDateTime.now())
                        .build();


        return ResponseEntity.ok(response);
    }
}