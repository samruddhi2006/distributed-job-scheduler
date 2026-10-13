package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class JobResponse {

    private Long id;
    private String name;
    private String description;
    private JobType type;
    private String scheduleExpression;
    private JobStatus status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime lastExecutedAt;
    private Integer maxRetries;
    private Integer retryDelaySeconds;
}
