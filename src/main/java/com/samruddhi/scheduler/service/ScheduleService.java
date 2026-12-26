package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.JobScheduleResponse;
import com.samruddhi.scheduler.dto.SchedulePreviewRequest;
import com.samruddhi.scheduler.dto.SchedulePreviewResponse;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.ScheduleType;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.scheduler.OccurrenceKeyGenerator;
import com.samruddhi.scheduler.scheduler.ScheduleValidator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * Read-only schedule utilities: validate/preview a schedule configuration and
 * report a job's persisted scheduling state. Preview uses the same
 * {@link OccurrenceKeyGenerator} as the live scheduler, so what the UI shows is
 * exactly what the engine computes (timezone + DST included).
 */
@Service
public class ScheduleService {

    private final JobRepository jobRepository;
    private final OccurrenceKeyGenerator keys;
    private final String globalMisfirePolicy;

    public ScheduleService(JobRepository jobRepository, OccurrenceKeyGenerator keys,
                           @Value("${scheduler.misfire-policy:LATEST_ONLY}") String globalMisfirePolicy) {
        this.jobRepository = jobRepository;
        this.keys = keys;
        String normalized = ScheduleValidator.normalizeMisfirePolicy(
                globalMisfirePolicy == null ? ScheduleValidator.LATEST_ONLY : globalMisfirePolicy);
        this.globalMisfirePolicy = normalized == null ? ScheduleValidator.LATEST_ONLY : normalized;
    }

    /** Returns validity + the next fire times (UTC) without persisting anything. */
    public SchedulePreviewResponse preview(SchedulePreviewRequest request) {
        try {
            return buildPreview(request);
        } catch (IllegalArgumentException e) {
            return SchedulePreviewResponse.builder()
                    .valid(false)
                    .message(e.getMessage())
                    .nextRuns(List.of())
                    .build();
        }
    }

    private SchedulePreviewResponse buildPreview(SchedulePreviewRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Request body is required");
        }
        int count = request.getCount() == null ? 5 : request.getCount();
        if (count < 1 || count > 50) {
            throw new IllegalArgumentException("count must be 1..50");
        }
        String timezone = request.getTimezone() == null || request.getTimezone().isBlank()
                ? "UTC" : request.getTimezone().strip();
        ScheduleValidator.validateTimezone(timezone);
        ZoneId zone = keys.zoneOf(timezone);
        ScheduleType type = resolveType(request);

        Instant now = Instant.now();
        List<LocalDateTime> nextRuns = new ArrayList<>();

        switch (type) {
            case CRON -> {
                if (request.getRunAt() != null || request.getDelay() != null) {
                    throw new IllegalArgumentException("runAt/delay are only valid for ONCE jobs");
                }
                if (request.getIntervalValue() != null || request.getIntervalUnit() != null) {
                    throw new IllegalArgumentException("intervalValue/intervalUnit are only valid for INTERVAL jobs");
                }
                String expression = request.getScheduleExpression() == null
                        ? null : request.getScheduleExpression().strip();
                ScheduleValidator.validateCron(expression);
                Instant cursor = now;
                for (int i = 0; i < count; i++) {
                    var slot = keys.nextSlot(expression, zone, cursor).orElse(null);
                    if (slot == null) break;
                    nextRuns.add(fromInstant(slot.slot().toInstant()));
                    cursor = slot.slot().toInstant();
                }
            }
            case INTERVAL -> {
                if (request.getRunAt() != null || request.getDelay() != null) {
                    throw new IllegalArgumentException("runAt/delay are only valid for ONCE jobs");
                }
                if (request.getScheduleExpression() != null && !request.getScheduleExpression().isBlank()) {
                    throw new IllegalArgumentException(
                            "scheduleExpression is not valid for INTERVAL jobs; use intervalValue and intervalUnit");
                }
                ScheduleValidator.validateInterval(request.getIntervalValue(), request.getIntervalUnit());
                Instant cursor = now;
                for (int i = 0; i < count; i++) {
                    var slot = keys.nextIntervalSlot(request.getIntervalUnit(), request.getIntervalValue(),
                            zone, cursor).orElse(null);
                    if (slot == null) break;
                    nextRuns.add(fromInstant(slot.slot().toInstant()));
                    cursor = slot.slot().toInstant();
                }
            }
            case ONCE -> {
                if (request.getScheduleExpression() != null && !request.getScheduleExpression().isBlank()) {
                    throw new IllegalArgumentException(
                            "scheduleExpression is not valid for ONCE jobs; use runAt or delay");
                }
                if (request.getIntervalValue() != null || request.getIntervalUnit() != null) {
                    throw new IllegalArgumentException("intervalValue/intervalUnit are only valid for INTERVAL jobs");
                }
                if (request.getRunAt() != null && request.getDelay() != null) {
                    throw new IllegalArgumentException("Provide either runAt or delay, not both");
                }
                Instant target;
                if (request.getRunAt() != null) {
                    target = request.getRunAt();
                } else if (request.getDelay() != null) {
                    if (request.getDelay() < 0) {
                        throw new IllegalArgumentException("delay must be >= 0 seconds");
                    }
                    target = now.plusSeconds(request.getDelay());
                } else {
                    target = now;
                }
                if (target.isBefore(now.minusSeconds(1))) {
                    throw new IllegalArgumentException("runAt is in the past: " + target);
                }
                if (target.isBefore(now)) target = now;
                nextRuns.add(fromInstant(target));
            }
        }

        return SchedulePreviewResponse.builder()
                .valid(true)
                .message("Schedule is valid")
                .scheduleType(type)
                .timezone(timezone)
                .nextRuns(nextRuns)
                .build();
    }

    private ScheduleType resolveType(SchedulePreviewRequest request) {
        if (request.getScheduleType() != null) return request.getScheduleType();
        if (request.getIntervalValue() != null || request.getIntervalUnit() != null) {
            return ScheduleType.INTERVAL;
        }
        if (request.getRunAt() != null || request.getDelay() != null) {
            return ScheduleType.ONCE;
        }
        if (request.getScheduleExpression() != null && !request.getScheduleExpression().isBlank()) {
            return ScheduleType.CRON;
        }
        return ScheduleType.ONCE;
    }

    @Transactional(readOnly = true)
    public JobScheduleResponse getSchedule(Long jobId) {
        Job job = jobRepository.findById(jobId)
                .orElseThrow(() -> new ResourceNotFoundException("Job not found with id " + jobId));
        return JobScheduleResponse.builder()
                .jobId(job.getId())
                .scheduleType(job.getScheduleType())
                .scheduleExpression(job.getScheduleExpression())
                .intervalValue(job.getIntervalValue())
                .intervalUnit(job.getIntervalUnit())
                .timezone(job.getTimezone())
                .runAt(job.getRunAt())
                .status(job.getStatus())
                .lastSlotAt(job.getLastSlotAt())
                .nextRunAt(job.getNextRunAt())
                .scheduleGeneration(job.getScheduleGeneration())
                .misfirePolicy(job.getMisfirePolicy())
                .effectiveMisfirePolicy(effectiveMisfirePolicy(job))
                .createdAt(job.getCreatedAt())
                .build();
    }

    private String effectiveMisfirePolicy(Job job) {
        try {
            String normalized = ScheduleValidator.normalizeMisfirePolicy(job.getMisfirePolicy());
            return normalized != null ? normalized : globalMisfirePolicy;
        } catch (IllegalArgumentException e) {
            return globalMisfirePolicy;
        }
    }

    private static LocalDateTime fromInstant(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
