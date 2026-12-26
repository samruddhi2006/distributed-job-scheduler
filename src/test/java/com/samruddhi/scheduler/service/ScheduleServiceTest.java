package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.JobScheduleResponse;
import com.samruddhi.scheduler.dto.SchedulePreviewRequest;
import com.samruddhi.scheduler.dto.SchedulePreviewResponse;
import com.samruddhi.scheduler.entity.IntervalUnit;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.ScheduleType;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.scheduler.OccurrenceKeyGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ScheduleServiceTest {

    @Mock JobRepository jobRepository;
    private final OccurrenceKeyGenerator keys = new OccurrenceKeyGenerator();
    private ScheduleService service;

    @BeforeEach
    void setUp() {
        service = new ScheduleService(jobRepository, keys, "LATEST_ONLY");
    }

    @Test
    void cronPreviewUsesJobTimezone() {
        SchedulePreviewRequest request = new SchedulePreviewRequest();
        request.setScheduleExpression("0 0 9 * * *");
        request.setTimezone("America/New_York");
        request.setCount(3);

        SchedulePreviewResponse response = service.preview(request);

        assertTrue(response.isValid());
        assertEquals(ScheduleType.CRON, response.getScheduleType());
        assertEquals(3, response.getNextRuns().size());
        ZoneId ny = ZoneId.of("America/New_York");
        LocalDateTime previous = null;
        for (LocalDateTime utc : response.getNextRuns()) {
            ZonedDateTime local = utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(ny);
            assertEquals(9, local.getHour());
            assertEquals(0, local.getMinute());
            if (previous != null) {
                assertTrue(utc.isAfter(previous));
            }
            previous = utc;
        }
    }

    @Test
    void intervalPreviewReturnsChronologicallySpacedRuns() {
        SchedulePreviewRequest request = new SchedulePreviewRequest();
        request.setScheduleType(ScheduleType.INTERVAL);
        request.setIntervalValue(5);
        request.setIntervalUnit(IntervalUnit.MINUTES);
        request.setTimezone("UTC");
        request.setCount(3);

        SchedulePreviewResponse response = service.preview(request);

        assertTrue(response.isValid());
        assertEquals(ScheduleType.INTERVAL, response.getScheduleType());
        assertEquals(3, response.getNextRuns().size());
        for (int i = 1; i < response.getNextRuns().size(); i++) {
            assertEquals(300L, Duration.between(
                    response.getNextRuns().get(i - 1), response.getNextRuns().get(i)).getSeconds());
        }
    }

    @Test
    void oncePreviewEchoesUtcRunAt() {
        Instant runAt = Instant.now().plusSeconds(300);
        SchedulePreviewRequest request = new SchedulePreviewRequest();
        request.setRunAt(runAt);

        SchedulePreviewResponse response = service.preview(request);

        assertTrue(response.isValid());
        assertEquals(ScheduleType.ONCE, response.getScheduleType());
        assertEquals(1, response.getNextRuns().size());
        assertEquals(LocalDateTime.ofInstant(runAt, ZoneOffset.UTC), response.getNextRuns().get(0));
    }

    @Test
    void invalidCronReturnsInvalidPreviewNotException() {
        SchedulePreviewRequest request = new SchedulePreviewRequest();
        request.setScheduleExpression("not-a-cron");

        SchedulePreviewResponse response = service.preview(request);

        assertFalse(response.isValid());
        assertTrue(response.getMessage().contains("Invalid cron"));
        assertTrue(response.getNextRuns().isEmpty());
    }

    @Test
    void invalidTimezoneReturnsInvalidPreview() {
        SchedulePreviewRequest request = new SchedulePreviewRequest();
        request.setScheduleExpression("0 * * * * *");
        request.setTimezone("Mars/Olympus");

        SchedulePreviewResponse response = service.preview(request);

        assertFalse(response.isValid());
        assertTrue(response.getMessage().contains("timezone"));
    }

    @Test
    void missingIntervalConfigurationReturnsInvalidPreview() {
        SchedulePreviewRequest request = new SchedulePreviewRequest();
        request.setScheduleType(ScheduleType.INTERVAL);
        request.setIntervalValue(5);

        SchedulePreviewResponse response = service.preview(request);

        assertFalse(response.isValid());
        assertTrue(response.getMessage().contains("intervalUnit"));
    }

    @Test
    void getScheduleReturnsPersistedCursorAndEffectivePolicy() {
        LocalDateTime cursor = LocalDateTime.now(ZoneOffset.UTC).minusMinutes(5);
        LocalDateTime next = cursor.plusMinutes(5);
        Job job = Job.builder().id(9L).name("j").type(JobType.API)
                .scheduleType(ScheduleType.INTERVAL)
                .intervalValue(5).intervalUnit(IntervalUnit.MINUTES)
                .timezone("UTC").status(JobStatus.ACTIVE)
                .lastSlotAt(cursor).nextRunAt(next)
                .scheduleGeneration(2L)
                .build();
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job));

        JobScheduleResponse response = service.getSchedule(9L);

        assertEquals(9L, response.getJobId());
        assertEquals(ScheduleType.INTERVAL, response.getScheduleType());
        assertEquals(Integer.valueOf(5), response.getIntervalValue());
        assertEquals(IntervalUnit.MINUTES, response.getIntervalUnit());
        assertEquals(cursor, response.getLastSlotAt());
        assertEquals(next, response.getNextRunAt());
        assertEquals("LATEST_ONLY", response.getEffectiveMisfirePolicy());
    }

    @Test
    void getScheduleNormalizesRunOnceOverride() {
        Job job = Job.builder().id(9L).name("j").type(JobType.API)
                .scheduleType(ScheduleType.CRON).scheduleExpression("0 * * * * *")
                .timezone("UTC").status(JobStatus.ACTIVE).misfirePolicy("RUN_ONCE").build();
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job));

        JobScheduleResponse response = service.getSchedule(9L);

        assertEquals("LATEST_ONLY", response.getEffectiveMisfirePolicy());
    }

    @Test
    void getScheduleUnknownJobIs404() {
        when(jobRepository.findById(99L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.getSchedule(99L));
    }
}
