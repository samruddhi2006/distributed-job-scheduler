package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.WorkerLiveness;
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

    /** Administrative intent; false while disabled/offline. */
    @Builder.Default
    private boolean enabled = true;

    /** Administrative acceptance intent; true while draining. */
    private boolean draining;

    /** Observed liveness, separate from administrative intent. */
    private WorkerLiveness liveness;

    /** Seconds since the persisted heartbeat (null when never recorded). */
    private Long heartbeatAgeSeconds;

    private LocalDateTime lastHeartbeat;

    private String capabilities;

    private String softwareVersion;

    private Integer maxConcurrency;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}