package com.samruddhi.scheduler.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkerJobExecutionResponse {

    private boolean success;

    private String message;

    /** Truncated executor output (max 64KB). */
    private String output;

    private Long executionId;
}