package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.IntervalUnit;
import com.samruddhi.scheduler.entity.ScheduleType;
import lombok.Data;

import java.time.Instant;

@Data
public class SchedulePreviewRequest {

    /** Optional: inferred when omitted. */
    private ScheduleType scheduleType;

    private String scheduleExpression;
    private Integer intervalValue;
    private IntervalUnit intervalUnit;
    private Instant runAt;
    private Long delay;
    private String timezone;

    /** Number of upcoming fire times to return (default 5, bounded 1..50). */
    private Integer count;
}
