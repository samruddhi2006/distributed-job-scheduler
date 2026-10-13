package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.AttemptStatus;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
public class JobAttemptResponse {

    private Long id;
    private Long runId;
    private Integer attemptNumber;
    private Long workerId;
    private UUID leaseToken;
    private AttemptStatus status;
    private String output;
    private String error;
    private LocalDateTime startedAt;
    private LocalDateTime endedAt;
}
