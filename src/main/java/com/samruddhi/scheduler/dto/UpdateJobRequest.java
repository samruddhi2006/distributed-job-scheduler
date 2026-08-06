package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class UpdateJobRequest {

    @NotBlank
    private String name;

    private String description;

    @NotNull
    private JobType type;

    @NotBlank
    private String scheduleExpression;

    @NotNull
    private JobStatus status;

    private Integer maxRetries;

    private Integer retryDelaySeconds;
}