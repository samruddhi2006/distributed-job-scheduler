package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.IntervalUnit;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.ScheduleType;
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

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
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
                jobRepository, runRepository, jobRunService, keys, metrics, 500, "LATEST_ONLY", 0);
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
    void onceJobIsNeverMaterializedByTheCronLoop() {
        Job j = job();
        j.setScheduleType(ScheduleType.ONCE);
        j.setScheduleExpression(null);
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
                jobRepository, runRepository, jobRunService, keys, metrics, 500, "FULL_CATCH_UP", 0));
    }

    @Test
    void skipPolicyDropsMissedSlotsAndAdvancesCursor() {
        schedulingService = new SchedulingService(
                jobRepository, runRepository, jobRunService, keys, metrics, 500, "SKIP", 0);
        Job j = job();
        // Cursor an hour back with a per-minute cron => many due slots.
        when(jobRepository.findByIdForUpdate(9L)).thenReturn(Optional.of(j));

        var result = schedulingService.ensureDueRun(9L);

        assertTrue(result.isEmpty());
        verify(jobRunService, never()).getOrCreateRun(any(), anyString(), anyInt());
        assertNotNull(j.getLastSlotAt());
        assertNotNull(j.getNextRunAt());
    }

    @Test
    void catchUpPolicyMaterializesAllBoundedDueSlots() {
        schedulingService = new SchedulingService(
                jobRepository, runRepository, jobRunService, keys, metrics, 3, "CATCH_UP", 0);
        Job j = job();
        when(jobRepository.findByIdForUpdate(9L)).thenReturn(Optional.of(j));
        JobRun created = JobRun.builder().id(1L).occurrenceKey("k")
                .status(RunStatus.QUEUED).attemptCount(0).maxAttempts(4).build();
        when(jobRunService.getOrCreateRun(any(), anyString(), anyInt())).thenReturn(created);

        var result = schedulingService.ensureDueRun(9L);

        assertTrue(result.isPresent());
        // Bound = maxCatchupIterations + 1 (the first due slot plus up to N more).
        verify(jobRunService, times(4)).getOrCreateRun(any(), anyString(), anyInt());
    }

    @Test
    void thresholdTreatsFreshlyDueSlotAsNotMissedUnderSkip() {
        schedulingService = new SchedulingService(
                jobRepository, runRepository, jobRunService, keys, metrics, 500, "SKIP", 3600);
        Job j = job();
        // Place the cursor just before the most recent minute boundary so exactly
        // one slot is due (that boundary) and the next is in the future. The due
        // slot is at most 60s old, inside the 3600s threshold, so SKIP runs it.
        j.setLastSlotAt(LocalDateTime.now(ZoneOffset.UTC)
                .truncatedTo(java.time.temporal.ChronoUnit.MINUTES).minusMinutes(1));
        when(jobRepository.findByIdForUpdate(9L)).thenReturn(Optional.of(j));
        JobRun created = JobRun.builder().id(1L).occurrenceKey("k")
                .status(RunStatus.QUEUED).attemptCount(0).maxAttempts(4).build();
        when(jobRunService.getOrCreateRun(any(), anyString(), anyInt())).thenReturn(created);

        var result = schedulingService.ensureDueRun(9L);

        assertTrue(result.isPresent());
    }

    private Job intervalJob(IntervalUnit unit, int value, Duration sinceLastSlot) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);
        return Job.builder().id(10L).name("iv").type(JobType.API)
                .scheduleType(ScheduleType.INTERVAL)
                .intervalValue(value).intervalUnit(unit)
                .status(JobStatus.ACTIVE).allowOverlap(true).maxRetries(0).timezone("UTC")
                .createdAt(now.minusDays(2))
                .lastSlotAt(now.minus(sinceLastSlot))
                .build();
    }

    private JobRun stubRunCreation() {
        JobRun created = JobRun.builder().id(2L).occurrenceKey("k")
                .status(RunStatus.QUEUED).attemptCount(0).maxAttempts(1).build();
        when(runRepository.existsByJobIdAndStatusIn(org.mockito.ArgumentMatchers.anyLong(), any())).thenReturn(false);
        when(runRepository.findByJobIdAndOccurrenceKey(org.mockito.ArgumentMatchers.anyLong(), anyString()))
                .thenReturn(Optional.empty());
        when(jobRunService.getOrCreateRun(any(), anyString(), anyInt())).thenReturn(created);
        return created;
    }

    @Test
    void intervalJobMaterializesDueSlotAndComputesNextRun() {
        Job j = intervalJob(IntervalUnit.MINUTES, 5, Duration.ofMinutes(6));
        LocalDateTime expectedLatest = j.getLastSlotAt().plusMinutes(5);
        when(jobRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(j));
        stubRunCreation();

        var result = schedulingService.ensureDueRun(10L);

        assertTrue(result.isPresent());
        var keyCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(jobRunService).getOrCreateRun(eq(j), keyCaptor.capture(), eq(1));
        assertTrue(keyCaptor.getValue().startsWith("interval:UTC:"));
        assertEquals(expectedLatest, j.getLastSlotAt());
        assertEquals(expectedLatest.plusMinutes(5), j.getNextRunAt());
    }

    @Test
    void intervalFutureSlotOnlyPublishesNextRunAt() {
        Job j = intervalJob(IntervalUnit.HOURS, 2, Duration.ofMinutes(1));
        when(jobRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(j));

        assertTrue(schedulingService.ensureDueRun(10L).isEmpty());

        assertNotNull(j.getNextRunAt());
        assertTrue(j.getNextRunAt().isAfter(LocalDateTime.now(ZoneOffset.UTC).plusHours(1)));
        verifyNoInteractions(jobRunService);
    }

    @Test
    void catchUpSkipsSlotsOlderThanMaxMissedAge() {
        schedulingService = new SchedulingService(
                jobRepository, runRepository, jobRunService, keys, metrics, 500, "CATCH_UP", 0, 7200);
        // Due slots: -4h10, -3h10, -2h10, -1h10, -10m. Cutoff 2h => 3 skipped, 2 kept.
        Job j = intervalJob(IntervalUnit.HOURS, 1, Duration.ofHours(5).plusMinutes(10));
        LocalDateTime expectedLatest = j.getLastSlotAt().plusHours(5);
        when(jobRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(j));
        stubRunCreation();

        var result = schedulingService.ensureDueRun(10L);

        assertTrue(result.isPresent());
        verify(jobRunService, times(2)).getOrCreateRun(any(), anyString(), anyInt());
        verify(metrics).misfireSlotsSkipped(3);
        assertEquals(expectedLatest, j.getLastSlotAt());
    }

    @Test
    void fullyStaleBacklogIsSkippedAndCursorResetsToNow() {
        schedulingService = new SchedulingService(
                jobRepository, runRepository, jobRunService, keys, metrics, 500, "CATCH_UP", 0, 3600);
        // Last slot 20h ago, interval 6h => latest due slot is 2h old (> 1h cutoff).
        Job j = intervalJob(IntervalUnit.HOURS, 6, Duration.ofHours(20));
        when(jobRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(j));

        assertTrue(schedulingService.ensureDueRun(10L).isEmpty());

        verifyNoInteractions(jobRunService);
        verify(metrics).misfireSlotsSkipped(3);
        assertTrue(j.getLastSlotAt().isAfter(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1)));
        assertTrue(j.getNextRunAt().isAfter(LocalDateTime.now(ZoneOffset.UTC).plusHours(5)));
    }

    @Test
    void truncatedCollapsingBacklogResetsCursorWithoutMaterializing() {
        schedulingService = new SchedulingService(
                jobRepository, runRepository, jobRunService, keys, metrics, 3, "LATEST_ONLY", 0, 86400);
        Job j = intervalJob(IntervalUnit.SECONDS, 1, Duration.ofSeconds(10));
        when(jobRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(j));

        assertTrue(schedulingService.ensureDueRun(10L).isEmpty());

        verifyNoInteractions(jobRunService);
        verify(metrics).misfireSlotsSkipped(4);
        assertTrue(j.getLastSlotAt().isAfter(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1)));
        assertTrue(j.getNextRunAt().isAfter(LocalDateTime.now(ZoneOffset.UTC)));
    }

    @Test
    void runOnceAliasCollapsesToLatestSlot() {
        // Constructor accepts RUN_ONCE as alias for LATEST_ONLY.
        schedulingService = new SchedulingService(
                jobRepository, runRepository, jobRunService, keys, metrics, 500, "RUN_ONCE", 0);
        Job j = job();
        j.setMisfirePolicy("RUN_ONCE");
        when(jobRepository.findByIdForUpdate(9L)).thenReturn(Optional.of(j));
        stubRunCreation();

        var result = schedulingService.ensureDueRun(9L);

        assertTrue(result.isPresent());
        verify(jobRunService, times(1)).getOrCreateRun(any(), anyString(), anyInt());
        verify(metrics).misfireSlotsSkipped(org.mockito.ArgumentMatchers.intThat(n -> n > 0));
    }
}
