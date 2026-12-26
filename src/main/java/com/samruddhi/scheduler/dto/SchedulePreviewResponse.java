package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.ScheduleType;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
public class SchedulePreviewResponse {

    private boolean valid;
    private String message;
    private ScheduleType scheduleType;
    private String timezone;
    /** Next fire times as UTC instants, in chronological order. */
    private List<LocalDateTime> nextRuns;
}
