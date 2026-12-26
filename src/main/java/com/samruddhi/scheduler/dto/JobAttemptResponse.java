package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.AttemptStatus;
import com.samruddhi.scheduler.entity.FailureCategory;
import com.samruddhi.scheduler.entity.RetryDecision;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class JobAttemptResponse {

    private Long id;
    private Long runId;
    private Integer attemptNumber;
    private Long workerId;
    // NOTE: no leaseToken — fencing tokens authenticate dispatch-time claims
    // and must never be served back through history APIs (matches openapi.yaml).
    private AttemptStatus status;
    private String output;
    private String error;
    private FailureCategory failureCategory;
    private RetryDecision retryDecision;
    private Long retryDelaySeconds;
    private LocalDateTime nextRetryAt;
    private Boolean leaseExpired;
    private String errorCode;
    private LocalDateTime startedAt;
    private LocalDateTime endedAt;
}
