package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.ApiResponse;
import com.samruddhi.scheduler.dto.JobRunResponse;
import com.samruddhi.scheduler.dto.PaginatedResponse;
import com.samruddhi.scheduler.dto.QueueSummaryResponse;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.service.QueueService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;

@RestController
@RequestMapping("/queue")
public class QueueController {

    private final QueueService queueService;

    public QueueController(QueueService queueService) {
        this.queueService = queueService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<QueueSummaryResponse>> summary() {
        return ResponseEntity.ok(ApiResponse.<QueueSummaryResponse>builder()
                .success(true)
                .message("Queue summary fetched successfully")
                .data(queueService.summary())
                .timestamp(LocalDateTime.now())
                .build());
    }

    @GetMapping("/runs")
    public ResponseEntity<ApiResponse<PaginatedResponse<JobRunResponse>>> runs(
            @RequestParam(required = false) RunStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(ApiResponse.<PaginatedResponse<JobRunResponse>>builder()
                .success(true)
                .message("Queue runs fetched successfully")
                .data(queueService.list(status, page, size))
                .timestamp(LocalDateTime.now())
                .build());
    }
}
