package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.ApiResponse;
import com.samruddhi.scheduler.dto.CreateJobRequest;
import com.samruddhi.scheduler.dto.UpdateJobRequest;
import com.samruddhi.scheduler.service.JobService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import com.samruddhi.scheduler.dto.JobResponse;
import com.samruddhi.scheduler.dto.PaginatedResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import java.time.LocalDateTime;


@RestController
@RequestMapping("/jobs")
public class JobController {

    private final JobService jobService;

    public JobController(JobService jobService) {
        this.jobService = jobService;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<JobResponse>> createJob(
            @Valid @RequestBody CreateJobRequest request) {


        JobResponse response = jobService.createJob(request);


        ApiResponse<JobResponse> apiResponse =
                ApiResponse.<JobResponse>builder()
                        .success(true)
                        .message("Job created successfully")
                        .data(response)
                        .timestamp(LocalDateTime.now())
                        .build();


        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(apiResponse);
    }

    @PutMapping("/{id}")
    public ResponseEntity<ApiResponse<JobResponse>> updateJob(
            @PathVariable Long id,
            @Valid @RequestBody UpdateJobRequest request) {

        JobResponse response = jobService.updateJob(id, request);

        ApiResponse<JobResponse> apiResponse =
                ApiResponse.<JobResponse>builder()
                        .success(true)
                        .message("Job updated successfully")
                        .data(response)
                        .timestamp(LocalDateTime.now())
                        .build();

        return ResponseEntity.ok(apiResponse);
    }



    @GetMapping
    public ResponseEntity<ApiResponse<PaginatedResponse<JobResponse>>> listJobs(
            @RequestParam(required = false) com.samruddhi.scheduler.entity.JobStatus status,
            @RequestParam(required = false) com.samruddhi.scheduler.entity.JobType type,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {


        ApiResponse<PaginatedResponse<JobResponse>> response =
                ApiResponse.<PaginatedResponse<JobResponse>>builder()
                        .success(true)
                        .message("Jobs fetched successfully")
                        .data(jobService.listJobs(status, type, search, page, size))
                        .timestamp(LocalDateTime.now())
                        .build();


        return ResponseEntity.ok(response);
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<JobResponse>> getJobById(
            @PathVariable Long id) {


        ApiResponse<JobResponse> response =
                ApiResponse.<JobResponse>builder()
                        .success(true)
                        .message("Job fetched successfully")
                        .data(jobService.getJobById(id))
                        .timestamp(LocalDateTime.now())
                        .build();


        return ResponseEntity.ok(response);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteJob(
            @PathVariable Long id) {

        jobService.deleteJob(id);

        ApiResponse<Void> response =
                ApiResponse.<Void>builder()
                        .success(true)
                        .message("Job deleted successfully")
                        .timestamp(LocalDateTime.now())
                        .build();

        return ResponseEntity.ok(response);
    }

    @PatchMapping("/{id}/pause")
    public ResponseEntity<ApiResponse<JobResponse>> pauseJob(
            @PathVariable Long id) {

        JobResponse response = jobService.pauseJob(id);

        ApiResponse<JobResponse> apiResponse =
                ApiResponse.<JobResponse>builder()
                        .success(true)
                        .message("Job paused successfully")
                        .data(response)
                        .timestamp(LocalDateTime.now())
                        .build();

        return ResponseEntity.ok(apiResponse);
    }

    @PatchMapping("/{id}/resume")
    public ResponseEntity<ApiResponse<JobResponse>> resumeJob(
            @PathVariable Long id) {

        JobResponse response = jobService.resumeJob(id);

        ApiResponse<JobResponse> apiResponse =
                ApiResponse.<JobResponse>builder()
                        .success(true)
                        .message("Job resumed successfully")
                        .data(response)
                        .timestamp(LocalDateTime.now())
                        .build();

        return ResponseEntity.ok(apiResponse);
    }
}

//
//POST   /jobs
//GET    /jobs
//GET    /jobs/{id}
//
//PUT    /jobs/{id}
//
//DELETE /jobs/{id}
//
//PATCH  /jobs/{id}/pause
//
//PATCH  /jobs/{id}/resume