package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.ApiResponse;
import com.samruddhi.scheduler.dto.JobScheduleResponse;
import com.samruddhi.scheduler.dto.SchedulePreviewRequest;
import com.samruddhi.scheduler.dto.SchedulePreviewResponse;
import com.samruddhi.scheduler.service.ScheduleService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;

/**
 * Schedule validation/preview and persisted schedule inspection.
 * POST endpoints are ADMIN-only; GET is ADMIN/OPERATOR (see SecurityConfig).
 */
@RestController
@RequestMapping("/jobs")
public class ScheduleController {

    private final ScheduleService scheduleService;

    public ScheduleController(ScheduleService scheduleService) {
        this.scheduleService = scheduleService;
    }

    /** Validates a schedule and returns its next fire times (UTC). */
    @PostMapping("/schedule/preview")
    public ResponseEntity<ApiResponse<SchedulePreviewResponse>> preview(
            @RequestBody SchedulePreviewRequest request) {
        return ok("Schedule preview generated", scheduleService.preview(request));
    }

    /** Validates a schedule without computing a preview list. */
    @PostMapping("/schedule/validate")
    public ResponseEntity<ApiResponse<SchedulePreviewResponse>> validate(
            @RequestBody SchedulePreviewRequest request) {
        return ok("Schedule validated", scheduleService.preview(request));
    }

    /** Persisted scheduling state (cursor, next run, effective misfire policy). */
    @GetMapping("/{id}/schedule")
    public ResponseEntity<ApiResponse<JobScheduleResponse>> getSchedule(@PathVariable Long id) {
        return ok("Job schedule fetched successfully", scheduleService.getSchedule(id));
    }

    private <T> ResponseEntity<ApiResponse<T>> ok(String message, T data) {
        return ResponseEntity.ok(ApiResponse.<T>builder()
                .success(true)
                .message(message)
                .data(data)
                .timestamp(LocalDateTime.now())
                .build());
    }
}
