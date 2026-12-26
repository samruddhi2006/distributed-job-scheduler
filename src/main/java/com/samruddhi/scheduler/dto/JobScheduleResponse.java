package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.IntervalUnit;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.ScheduleType;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class JobScheduleResponse {

    private Long jobId;
    private ScheduleType scheduleType;
    private String scheduleExpression;
    private Integer intervalValue;
    private IntervalUnit intervalUnit;
    private String timezone;
    private LocalDateTime runAt;
    private JobStatus status;
    private LocalDateTime lastSlotAt;
    private LocalDateTime nextRunAt;
    private Long scheduleGeneration;
    private String misfirePolicy;
    private String effectiveMisfirePolicy;
    private LocalDateTime createdAt;
}
