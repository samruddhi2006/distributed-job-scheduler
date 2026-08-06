package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.ExecutionStatus;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class JobExecutionResponse {

    private Long id;

    private Long jobId;

    private Long workerId;

    private ExecutionStatus status;

    private LocalDateTime startTime;

    private LocalDateTime endTime;

    private Integer attemptNumber;

    private String errorMessage;

    private LocalDateTime createdAt;

    private Integer retryCount;
}