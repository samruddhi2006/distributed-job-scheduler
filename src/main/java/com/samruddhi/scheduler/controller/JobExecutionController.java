package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.ApiResponse;
import com.samruddhi.scheduler.dto.JobExecutionResponse;
import com.samruddhi.scheduler.service.JobExecutionService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/executions")
public class JobExecutionController {

    private final JobExecutionService jobExecutionService;


    public JobExecutionController(JobExecutionService jobExecutionService) {
        this.jobExecutionService = jobExecutionService;
    }


    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<JobExecutionResponse>> getExecutionById(
            @PathVariable Long id) {


        ApiResponse<JobExecutionResponse> response =
                ApiResponse.<JobExecutionResponse>builder()
                        .success(true)
                        .message("Execution fetched successfully")
                        .data(jobExecutionService.getExecutionById(id))
                        .timestamp(LocalDateTime.now())
                        .build();


        return ResponseEntity.ok(response);
    }

    @GetMapping("/job/{jobId}")
    public ResponseEntity<ApiResponse<List<JobExecutionResponse>>> getExecutionHistory(
            @PathVariable Long jobId) {

        ApiResponse<List<JobExecutionResponse>> response =
                ApiResponse.<List<JobExecutionResponse>>builder()
                        .success(true)
                        .message("Executions fetched successfully")
                        .data(jobExecutionService.getExecutionsByJobId(jobId))
                        .timestamp(LocalDateTime.now())
                        .build();

        return ResponseEntity.ok(response);
    }
}