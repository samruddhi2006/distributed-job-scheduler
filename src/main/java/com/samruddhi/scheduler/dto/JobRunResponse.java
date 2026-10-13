package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.RunStatus;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class JobRunResponse {

    private Long id;
    private Long jobId;
    private String occurrenceKey;
    private RunStatus status;
    private Integer attemptCount;
    private Integer maxAttempts;
    private LocalDateTime nextAttemptAt;
    private Long ownerWorkerId;
    private Long fencing;
    private Boolean cancelRequested;
    /** Latest attempt error, null when none — populated on single-get and pages. */
    private String failureReason;
    /** Wall-clock span from first attempt start to last attempt end, ms; null when no attempts. */
    private Long durationMs;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
