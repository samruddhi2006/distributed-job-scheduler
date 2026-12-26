package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.IntervalUnit;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class UpdateJobRequest {

    @NotBlank
    private String name;

    private String description;

    @NotNull
    private JobType type;

    /** Cron expression; required for CRON jobs, must be blank for INTERVAL/ONCE jobs. */
    private String scheduleExpression;

    /** Fixed-rate interval magnitude; required for INTERVAL jobs. */
    private Integer intervalValue;

    /** Fixed-rate interval unit; required for INTERVAL jobs. */
    private IntervalUnit intervalUnit;

    @NotNull
    private JobStatus status;

    @Min(0)
    private Integer maxRetries;

    @Min(0)
    private Integer retryDelaySeconds;

    @Size(max = 262144, message = "payload must be <= 256KB")
    private String payload;

    private String timezone;
    private Boolean allowOverlap;

    @Min(1)
    private Integer timeoutSeconds;

    private String misfirePolicy;

    /**
     * Optional optimistic-locking version from a prior GET. When present and
     * stale, the update is rejected with 409 instead of silently overwriting
     * another operator's change. Omit to force-write (e.g. automation).
     */
    private Long version;
}