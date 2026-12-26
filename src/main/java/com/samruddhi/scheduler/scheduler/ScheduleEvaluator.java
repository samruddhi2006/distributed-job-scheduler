package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.ScheduleType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;

/**
 * Timezone- and cursor-aware due check for recurring schedules.
 *
 * <p>The cursor ({@code lastSlotAt}, else {@code createdAt}) and the computed
 * next slot are UTC instants; cron wall-clock math runs in the job's configured
 * IANA zone, so non-UTC jobs fire at the correct instant. ONCE jobs are driven
 * by their persisted run and are never due through this gate.
 */
@Component
public class ScheduleEvaluator {

    private static final Logger log =
            LoggerFactory.getLogger(ScheduleEvaluator.class);

    private final OccurrenceKeyGenerator keys;

    public ScheduleEvaluator() {
        this(new OccurrenceKeyGenerator());
    }

    @Autowired
    public ScheduleEvaluator(OccurrenceKeyGenerator keys) {
        this.keys = keys;
    }

    public boolean isDue(Job job) {
        if (job == null) return false;

        ScheduleType type = job.getScheduleType() == null ? ScheduleType.CRON : job.getScheduleType();
        if (type == ScheduleType.ONCE) {
            return false;
        }
        if (type == ScheduleType.CRON
                && (job.getScheduleExpression() == null || job.getScheduleExpression().isBlank())) {
            return false;
        }

        LocalDateTime cursor = job.getLastSlotAt() != null
                ? job.getLastSlotAt()
                : job.getCreatedAt();
        if (cursor == null) {
            log.warn("Cannot evaluate schedule for job {} because cursor and createdAt are null",
                    job.getName());
            return false;
        }

        ZoneId zone = keys.zoneOf(job.getTimezone());
        Instant after = cursor.toInstant(ZoneOffset.UTC);
        Optional<OccurrenceKeyGenerator.Slot> next = keys.nextSlotFor(job, zone, after);
        if (next.isEmpty()) {
            log.warn("Could not compute next slot for job {} (type={})", job.getName(), type);
            return false;
        }

        boolean due = !next.get().slot().toInstant().isAfter(Instant.now());
        log.debug("Job {} - cursor={}, nextSlot={}, due={}",
                job.getName(), cursor, next.get().slot(), due);
        return due;
    }
}
