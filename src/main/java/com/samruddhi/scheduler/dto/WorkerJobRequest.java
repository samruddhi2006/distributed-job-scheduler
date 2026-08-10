package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.JobType;
import lombok.Data;

@Data
public class WorkerJobRequest {

    private Long executionId;

    private Long jobId;

    private String name;

    private String description;

    private JobType type;

    private String scheduleExpression;

}

