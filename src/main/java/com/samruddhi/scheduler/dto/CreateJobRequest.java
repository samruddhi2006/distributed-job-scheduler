package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.IntervalUnit;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.ScheduleType;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.Instant;

@Data
public class CreateJobRequest {

    @NotBlank
    private String name;

    private String description;

    @NotNull
    private JobType type;

    /**
     * CRON, INTERVAL or ONCE. Optional: inferred from intervalValue/intervalUnit
     * (INTERVAL), runAt/delay (ONCE) or a present scheduleExpression (CRON);
     * with none of those, defaults to an immediate ONCE job.
     */
    private ScheduleType scheduleType;

    /** Cron expression. Required for CRON; rejected for INTERVAL/ONCE. */
    private String scheduleExpression;

    /** Fixed-rate interval magnitude (>= 1) for INTERVAL jobs. */
    private Integer intervalValue;

    /** Fixed-rate interval unit for INTERVAL jobs. */
    private IntervalUnit intervalUnit;

    /** Absolute UTC execution instant for a ONCE job (ISO-8601, e.g. ...Z). */
    private Instant runAt;

    /** Relative delay in seconds for a ONCE job. Mutually exclusive with runAt. */
    @Min(0)
    private Long delay;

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
}
