package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.ApiResponse;
import com.samruddhi.scheduler.dto.MonitoringSummaryResponse;
import com.samruddhi.scheduler.service.MonitoringService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;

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
}
