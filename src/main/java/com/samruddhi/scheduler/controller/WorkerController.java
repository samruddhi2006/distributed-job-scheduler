package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.ApiResponse;
import com.samruddhi.scheduler.dto.CreateWorkerRequest;
import com.samruddhi.scheduler.dto.PaginatedResponse;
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

        // Upsert by workerName: 201 on first registration, 200 replay when the
        // worker already exists (matches the documented idempotent convention).
        var registration = workerService.registerWorkerDetailed(request);
        ApiResponse<WorkerResponse> response =
                ApiResponse.<WorkerResponse>builder()
                        .success(true)
                        .message(registration.created()
                                ? "Worker registered successfully"
                                : "Worker already registered")
                        .data(registration.response())
                        .timestamp(LocalDateTime.now())
                        .build();


        return ResponseEntity
                .status(registration.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(response);
    }



    @GetMapping
    public ResponseEntity<ApiResponse<PaginatedResponse<WorkerResponse>>> listWorkers(
            @RequestParam(required = false) com.samruddhi.scheduler.entity.WorkerStatus status,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {


        ApiResponse<PaginatedResponse<WorkerResponse>> response =
                ApiResponse.<PaginatedResponse<WorkerResponse>>builder()
                        .success(true)
                        .message("Workers fetched successfully")
                        .data(workerService.listWorkers(status, search, page, size))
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

    @PostMapping("/{id}/heartbeat")
    public ResponseEntity<ApiResponse<WorkerResponse>> heartbeat(
            @PathVariable Long id) {

        ApiResponse<WorkerResponse> response =
                ApiResponse.<WorkerResponse>builder()
                        .success(true)
                        .message("Heartbeat recorded")
                        .data(workerService.updateHeartbeat(id))
                        .timestamp(LocalDateTime.now())
                        .build();

        return ResponseEntity.ok(response);
    }

    @GetMapping("/active")
    public ResponseEntity<ApiResponse<List<WorkerResponse>>> getActiveWorkers() {

        ApiResponse<List<WorkerResponse>> response =
                ApiResponse.<List<WorkerResponse>>builder()
                        .success(true)
                        .message("Active workers fetched successfully")
                        .data(workerService.getActiveWorkers())
                        .timestamp(LocalDateTime.now())
                        .build();

        return ResponseEntity.ok(response);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<WorkerResponse>> deregisterWorker(
            @PathVariable Long id) {

        ApiResponse<WorkerResponse> response =
                ApiResponse.<WorkerResponse>builder()
                        .success(true)
                        .message("Worker deregistered")
                        .data(workerService.deregisterWorker(id))
                        .timestamp(LocalDateTime.now())
                        .build();

        return ResponseEntity.ok(response);
    }

    @PostMapping("/{id}/drain")
    public ResponseEntity<ApiResponse<WorkerResponse>> drainWorker(
            @PathVariable Long id) {

        ApiResponse<WorkerResponse> response =
                ApiResponse.<WorkerResponse>builder()
                        .success(true)
                        .message("Worker draining")
                        .data(workerService.drainWorker(id))
                        .timestamp(LocalDateTime.now())
                        .build();

        return ResponseEntity.ok(response);
    }

    @PostMapping("/{id}/enable")
    public ResponseEntity<ApiResponse<WorkerResponse>> enableWorker(
            @PathVariable Long id) {

        ApiResponse<WorkerResponse> response =
                ApiResponse.<WorkerResponse>builder()
                        .success(true)
                        .message("Worker enabled")
                        .data(workerService.enableWorker(id))
                        .timestamp(LocalDateTime.now())
                        .build();

        return ResponseEntity.ok(response);
    }

    @PostMapping("/{id}/disable")
    public ResponseEntity<ApiResponse<WorkerResponse>> disableWorker(
            @PathVariable Long id) {

        ApiResponse<WorkerResponse> response =
                ApiResponse.<WorkerResponse>builder()
                        .success(true)
                        .message("Worker disabled")
                        .data(workerService.disableWorker(id))
                        .timestamp(LocalDateTime.now())
                        .build();

        return ResponseEntity.ok(response);
    }
}