package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.IntervalUnit;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.PublicStatus;
import com.samruddhi.scheduler.entity.ScheduleType;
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
    private ScheduleType scheduleType;
    private String scheduleExpression;
    /** Fixed-rate interval magnitude for INTERVAL jobs; null otherwise. */
    private Integer intervalValue;
    /** Fixed-rate interval unit for INTERVAL jobs; null otherwise. */
    private IntervalUnit intervalUnit;
    /** UTC instant a ONCE job becomes eligible; null for CRON/INTERVAL. */
    private LocalDateTime runAt;
    private JobStatus status;
    /** Normalized public status (PENDING/RUNNING/COMPLETED/FAILED/RETRYING/CANCELLED). */
    private PublicStatus publicStatus;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime lastExecutedAt;
    /** UTC instant of the last scheduled slot materialized as a run. */
    private LocalDateTime lastSlotAt;
    /** Informational next fire time (UTC) for recurring jobs; null when unknown. */
    private LocalDateTime nextRunAt;
    private String payload;
    private Integer payloadVersion;
    private String timezone;
    private Boolean allowOverlap;
    private Integer timeoutSeconds;
    private Integer maxRetries;
    private Integer retryDelaySeconds;
    private String misfirePolicy;
    /** Optimistic-locking version: echo back on PUT to detect concurrent edits. */
    private Long version;
}
