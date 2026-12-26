package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.ApiResponse;
import com.samruddhi.scheduler.dto.MonitoringSummaryResponse;
import com.samruddhi.scheduler.dto.ExecutionTrendBucketResponse;
import com.samruddhi.scheduler.dto.JobHealthSummaryResponse;
import com.samruddhi.scheduler.dto.LongRunningRunResponse;
import com.samruddhi.scheduler.service.MonitoringService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.LocalDateTime;
import java.util.List;

/** Sanitized aggregates for the dashboard (ADMIN). No raw metrics exposure. */
@RestController
@RequestMapping("/monitoring")
public class MonitoringController {

    private final MonitoringService monitoringService;

    public MonitoringController(MonitoringService monitoringService) {
        this.monitoringService = monitoringService;
    }

    @GetMapping("/summary")
    public ResponseEntity<ApiResponse<MonitoringSummaryResponse>> summary() {
        return ResponseEntity.ok(ApiResponse.<MonitoringSummaryResponse>builder()
                .success(true).message("Monitoring summary fetched successfully")
                .data(monitoringService.summary()).timestamp(LocalDateTime.now()).build());
    }

    @GetMapping("/executions")
    public ResponseEntity<ApiResponse<List<ExecutionTrendBucketResponse>>> executions(
            @RequestParam(name = "window", defaultValue = "24h") String window) {
        return ResponseEntity.ok(ApiResponse.<List<ExecutionTrendBucketResponse>>builder()
                .success(true).message("Execution trends fetched successfully")
                .data(monitoringService.executions(window)).timestamp(LocalDateTime.now()).build());
    }

    @GetMapping("/jobs")
    public ResponseEntity<ApiResponse<List<JobHealthSummaryResponse>>> jobs() {
        return ResponseEntity.ok(ApiResponse.<List<JobHealthSummaryResponse>>builder()
                .success(true).message("Job health summaries fetched successfully")
                .data(monitoringService.jobs()).timestamp(LocalDateTime.now()).build());
    }

    @GetMapping("/long-running")
    public ResponseEntity<ApiResponse<List<LongRunningRunResponse>>> longRunning(
            @RequestParam(name = "thresholdMs", defaultValue = "300000") long thresholdMs) {
        return ResponseEntity.ok(ApiResponse.<List<LongRunningRunResponse>>builder()
                .success(true).message("Long-running executions fetched successfully")
                .data(monitoringService.longRunning(thresholdMs)).timestamp(LocalDateTime.now()).build());
    }
}