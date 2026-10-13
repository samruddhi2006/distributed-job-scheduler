package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.scheduler.OccurrenceKeyGenerator;
import jakarta.persistence.PessimisticLockException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SchedulingServiceTest {

    @Mock JobRepository jobRepository;
    @Mock JobRunRepository runRepository;
    @Mock JobRunService jobRunService;
    @Mock com.samruddhi.scheduler.metrics.SchedulerMetrics metrics;
    @Spy OccurrenceKeyGenerator keys = new OccurrenceKeyGenerator();

    SchedulingService schedulingService;

    @BeforeEach
    void setUp() {
        schedulingService = new SchedulingService(
                jobRepository, runRepository, jobRunService, keys, metrics, 500, "LATEST_ONLY");
    }

    private Job job() {
        // Cursor columns are UTC instants; build them in UTC explicitly so the
        // test is independent of the machine's system zone.
        return Job.builder().id(9L).name("j").type(JobType.API)
                .scheduleExpression("0 * * * * *").status(JobStatus.ACTIVE)
                .allowOverlap(true).maxRetries(3).timezone("UTC")
                .createdAt(LocalDateTime.now(ZoneOffset.UTC).minusHours(1)).build();
    }

    @Test
    void materializesDueRunAndAdvancesCursor() {
        Job j = job();
        when(jobRepository.findByIdForUpdate(9L)).thenReturn(Optional.of(j));
        when(runRepository.existsByJobIdAndStatusIn(anyLong(), any())).thenReturn(false);
        JobRun created = JobRun.builder().id(1L).occurrenceKey("k")
                .status(RunStatus.QUEUED).attemptCount(0).maxAttempts(4).build();
        when(jobRunService.getOrCreateRun(any(), anyString(), anyInt())).thenReturn(created);

        var result = schedulingService.ensureDueRun(9L);

        assertTrue(result.isPresent());
        assertNotNull(j.getLastSlotAt());
        assertNotNull(j.getNextRunAt());
        assertTrue(j.getLastSlotAt().isBefore(LocalDateTime.now(ZoneOffset.UTC).plusMinutes(1)));
        verify(jobRepository).save(j);
    }

    @Test
    void skipsInactiveJobs() {
        Job j = job();
        j.setStatus(JobStatus.PAUSED);
        when(jobRepository.findByIdForUpdate(9L)).thenReturn(Optional.of(j));
        assertTrue(schedulingService.ensureDueRun(9L).isEmpty());
        verifyNoInteractions(jobRunService);
    }

    @Test
    void lockContentionSkipsTick() {
        when(jobRepository.findByIdForUpdate(9L)).thenThrow(mock(PessimisticLockException.class));
        assertTrue(schedulingService.ensureDueRun(9L).isEmpty());
        verifyNoInteractions(jobRunService);
    }

    @Test
    void overlapDefersCreation() {
        Job j = job();
        j.setAllowOverlap(false);
        when(jobRepository.findByIdForUpdate(9L)).thenReturn(Optional.of(j));
        when(runRepository.existsByJobIdAndStatusIn(9L, List.of(RunStatus.QUEUED, RunStatus.RUNNING)))
                .thenReturn(true);
        assertTrue(schedulingService.ensureDueRun(9L).isEmpty());
        verify(jobRunService, never()).getOrCreateRun(any(), anyString(), anyInt());
    }

    @Test
    void futureSlotOnlyPublishesNextRunAt() {
        Job j = job();
        // Secondly cron far future relative to cursor: set cursor to now so next slot is future.
        j.setLastSlotAt(LocalDateTime.now(ZoneOffset.UTC));
        j.setScheduleExpression("0 0 0 1 1 *"); // yearly Jan 1
        when(jobRepository.findByIdForUpdate(9L)).thenReturn(Optional.of(j));
        assertTrue(schedulingService.ensureDueRun(9L).isEmpty());
        assertNotNull(j.getNextRunAt());
        verify(jobRunService, never()).getOrCreateRun(any(), anyString(), anyInt());
    }

    @Test
    void rejectsUnsupportedMisfirePolicy() {
        assertThrows(IllegalArgumentException.class, () -> new SchedulingService(
                jobRepository, runRepository, jobRunService, keys, metrics, 500, "FULL_CATCH_UP"));
    }
}
