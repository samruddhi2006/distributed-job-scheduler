package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.entity.IntervalUnit;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.ScheduleType;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScheduleEvaluatorTest {

    private final ScheduleEvaluator evaluator = new ScheduleEvaluator();

    @Test
    void onceJobIsNeverCronDue() {
        Job job = Job.builder().id(1L).name("once").type(JobType.API)
                .scheduleType(ScheduleType.ONCE).status(JobStatus.ACTIVE).build();

        assertFalse(evaluator.isDue(job));
    }

    @Test
    void nullOrBlankExpressionIsNotDue() {
        Job nullExpression = Job.builder().id(1L).name("n").type(JobType.API)
                .scheduleType(ScheduleType.CRON).status(JobStatus.ACTIVE).build();
        Job blankExpression = Job.builder().id(2L).name("b").type(JobType.API)
                .scheduleType(ScheduleType.CRON).scheduleExpression("  ").status(JobStatus.ACTIVE).build();

        assertFalse(evaluator.isDue(nullExpression));
        assertFalse(evaluator.isDue(blankExpression));
    }

    @Test
    void intervalJobIsDueWhenNextSlotHasPassed() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        Job job = Job.builder().id(1L).name("iv").type(JobType.API)
                .scheduleType(ScheduleType.INTERVAL)
                .intervalValue(5).intervalUnit(IntervalUnit.MINUTES)
                .status(JobStatus.ACTIVE).timezone("UTC")
                .lastSlotAt(now.minusMinutes(6)).build();

        assertTrue(evaluator.isDue(job));
    }

    @Test
    void intervalJobIsNotDueBeforeNextSlot() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        Job job = Job.builder().id(1L).name("iv").type(JobType.API)
                .scheduleType(ScheduleType.INTERVAL)
                .intervalValue(5).intervalUnit(IntervalUnit.MINUTES)
                .status(JobStatus.ACTIVE).timezone("UTC")
                .lastSlotAt(now.minusMinutes(1)).build();

        assertFalse(evaluator.isDue(job));
    }

    @Test
    void intervalWithoutValidConfigurationIsNotDue() {
        Job job = Job.builder().id(1L).name("iv").type(JobType.API)
                .scheduleType(ScheduleType.INTERVAL)
                .status(JobStatus.ACTIVE).timezone("UTC")
                .createdAt(LocalDateTime.now(ZoneOffset.UTC).minusHours(1)).build();

        assertFalse(evaluator.isDue(job));
    }

    @Test
    void cronEvaluationUsesUtcCursorAndJobTimezone() {
        Instant now = Instant.now();
        // Daily 09:00 America/New_York; cursor two days back => a slot is due.
        Job due = Job.builder().id(1L).name("ny").type(JobType.API)
                .scheduleType(ScheduleType.CRON).scheduleExpression("0 0 9 * * *")
                .status(JobStatus.ACTIVE).timezone("America/New_York")
                .lastSlotAt(LocalDateTime.ofInstant(now.minus(Duration.ofDays(2)), ZoneOffset.UTC))
                .build();
        assertTrue(evaluator.isDue(due));

        // Cursor now => the next 09:00 New York wall time is strictly future.
        Job notDue = Job.builder().id(2L).name("ny-future").type(JobType.API)
                .scheduleType(ScheduleType.CRON).scheduleExpression("0 0 9 * * *")
                .status(JobStatus.ACTIVE).timezone("America/New_York")
                .lastSlotAt(LocalDateTime.ofInstant(now, ZoneOffset.UTC))
                .build();
        assertFalse(evaluator.isDue(notDue));
    }

    @Test
    void lastSlotCursorTakesPrecedenceOverCreatedAt() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        Job job = Job.builder().id(1L).name("cursor").type(JobType.API)
                .scheduleType(ScheduleType.CRON).scheduleExpression("0 * * * * *")
                .status(JobStatus.ACTIVE).timezone("UTC")
                .createdAt(now.minusDays(1))
                .lastSlotAt(now.minusMinutes(2)).build();

        assertTrue(evaluator.isDue(job));
    }
}
