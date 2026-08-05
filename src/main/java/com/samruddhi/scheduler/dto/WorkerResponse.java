package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.WorkerStatus;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class WorkerResponse {

    private Long id;

    private String workerName;

    private String host;

    private Integer port;

    private WorkerStatus status;

    private LocalDateTime lastHeartbeat;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}