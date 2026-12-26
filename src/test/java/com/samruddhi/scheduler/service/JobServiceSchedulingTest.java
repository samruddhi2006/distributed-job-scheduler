package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.CancelJobResponse;
import com.samruddhi.scheduler.dto.CreateJobRequest;
import com.samruddhi.scheduler.dto.JobResponse;
import com.samruddhi.scheduler.dto.UpdateJobRequest;
import com.samruddhi.scheduler.entity.IntervalUnit;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.PublicStatus;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.ScheduleType;
import com.samruddhi.scheduler.repository.JobExecutionRepository;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class JobServiceSchedulingTest {

    @Mock JobRepository jobRepository;
    @Mock JobExecutionRepository jobExecutionRepository;
    @Mock JobRunRepository jobRunRepository;
    @Mock AuditService audit;
    @org.mockito.Spy com.samruddhi.scheduler.scheduler.OccurrenceKeyGenerator keys =
            new com.samruddhi.scheduler.scheduler.OccurrenceKeyGenerator();

    @InjectMocks JobService service;

    private void stubSaves(long id) {
        when(jobRepository.save(any(Job.class))).thenAnswer(inv -> {
            Job j = inv.getArgument(0);
            j.setId(id);
            return j;
        });
        lenient().when(jobRunRepository.save(any(JobRun.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private CreateJobRequest base() {
        CreateJobRequest r = new CreateJobRequest();
        r.setName("report");
        r.setType(JobType.API);
        r.setStatus(JobStatus.ACTIVE);
        return r;
    }

    @Test
    void immediateOnceJobCreatesOneDurableRunNow() {
        stubSaves(9L);
        CreateJobRequest request = base();
        request.setScheduleType(ScheduleType.ONCE);
        request.setMaxRetries(2);

        JobResponse response = service.createJob(request);

        assertEquals(ScheduleType.ONCE, response.getScheduleType());
        assertNull(response.getScheduleExpression());
        assertNotNull(response.getRunAt());
        assertEquals(PublicStatus.PENDING, response.getPublicStatus());

        ArgumentCaptor<JobRun> run = ArgumentCaptor.forClass(JobRun.class);
        verify(jobRunRepository).save(run.capture());
        assertEquals("once", run.getValue().getOccurrenceKey());
        assertEquals(RunStatus.QUEUED, run.getValue().getStatus());
        assertEquals(Integer.valueOf(3), run.getValue().getMaxAttempts());
        assertEquals(response.getRunAt(), run.getValue().getNextAttemptAt());
    }

    @Test
    void absoluteRunAtPersistsFutureEligibility() {
        stubSaves(9L);
        Instant target = Instant.now().plusSeconds(120);
        CreateJobRequest request = base();
        request.setScheduleType(ScheduleType.ONCE);
        request.setRunAt(target);

        JobResponse response = service.createJob(request);

        LocalDateTime expected = LocalDateTime.ofInstant(target, ZoneOffset.UTC);
        assertEquals(expected, response.getRunAt());
        ArgumentCaptor<JobRun> run = ArgumentCaptor.forClass(JobRun.class);
        verify(jobRunRepository).save(run.capture());
        assertEquals(expected, run.getValue().getNextAttemptAt());
    }

    @Test
    void relativeDelayComputesFutureEligibility() {
        stubSaves(9L);
        CreateJobRequest request = base();
        request.setDelay(30L);

        JobResponse response = service.createJob(request);

        assertEquals(ScheduleType.ONCE, response.getScheduleType());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        assertTrue(response.getRunAt().isAfter(now.plusSeconds(25)));
        assertTrue(response.getRunAt().isBefore(now.plusSeconds(40)));
    }

    @Test
    void runAtAndDelayTogetherAreRejected() {
        CreateJobRequest request = base();
        request.setRunAt(Instant.now().plusSeconds(60));
        request.setDelay(30L);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> service.createJob(request));
        assertTrue(e.getMessage().contains("either runAt or delay"));
        verify(jobRepository, never()).save(any());
    }

    @Test
    void pastRunAtIsRejected() {
        CreateJobRequest request = base();
        request.setRunAt(Instant.now().minusSeconds(3600));

        assertThrows(IllegalArgumentException.class, () -> service.createJob(request));
        verify(jobRepository, never()).save(any());
    }

    @Test
    void onceJobRejectsCronExpression() {
        CreateJobRequest request = base();
        request.setScheduleType(ScheduleType.ONCE);
        request.setScheduleExpression("0 * * * * *");

        assertThrows(IllegalArgumentException.class, () -> service.createJob(request));
        verify(jobRepository, never()).save(any());
    }

    @Test
    void cronJobRejectsRunAt() {
        CreateJobRequest request = base();
        request.setScheduleExpression("0 * * * * *");
        request.setRunAt(Instant.now().plusSeconds(60));

        assertThrows(IllegalArgumentException.class, () -> service.createJob(request));
        verify(jobRepository, never()).save(any());
    }

    @Test
    void cronJobStillRequiresExpression() {
        CreateJobRequest request = base();
        request.setScheduleType(ScheduleType.CRON);

        assertThrows(IllegalArgumentException.class, () -> service.createJob(request));
        verify(jobRepository, never()).save(any());
    }

    @Test
    void cronJobIsInferredFromExpressionAndCreatesNoRun() {
        stubSaves(9L);
        CreateJobRequest request = base();
        request.setScheduleExpression("0 */5 * * * *");

        JobResponse response = service.createJob(request);

        assertEquals(ScheduleType.CRON, response.getScheduleType());
        assertEquals("0 */5 * * * *", response.getScheduleExpression());
        assertNull(response.getRunAt());
        verify(jobRunRepository, never()).save(any());
    }

    @Test
    void cancelJobPausesAndCancelsQueuedRequestsRunning() {
        Job job = Job.builder().id(9L).name("j").type(JobType.API)
                .scheduleType(ScheduleType.CRON).scheduleExpression("0 * * * * *")
                .status(JobStatus.ACTIVE).build();
        JobRun queued = JobRun.builder().id(1L).occurrenceKey("k1").status(RunStatus.QUEUED)
                .attemptCount(0).maxAttempts(4).nextAttemptAt(LocalDateTime.now()).build();
        JobRun running = JobRun.builder().id(2L).occurrenceKey("k2").status(RunStatus.RUNNING)
                .attemptCount(1).maxAttempts(4).build();
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job));
        when(jobRepository.save(any(Job.class))).thenAnswer(i -> i.getArgument(0));
        when(jobRunRepository.findByJobIdAndStatus(9L, RunStatus.QUEUED)).thenReturn(List.of(queued));
        when(jobRunRepository.findByJobIdAndStatus(9L, RunStatus.RUNNING)).thenReturn(List.of(running));
        when(jobRunRepository.save(any(JobRun.class))).thenAnswer(i -> i.getArgument(0));

        CancelJobResponse result = service.cancelJob(9L);

        assertEquals(1, result.getCancelledQueued());
        assertEquals(1, result.getCancelRequestedRunning());
        assertEquals(JobStatus.PAUSED, job.getStatus());
        assertEquals(RunStatus.CANCELLED, queued.getStatus());
        assertNull(queued.getNextAttemptAt());
        assertTrue(running.getCancelRequested());
    }

    @Test
    void updatingOnceJobWithCronExpressionIsRejectedBeforeAnyWrite() {
        Job job = Job.builder().id(9L).name("j").type(JobType.API)
                .scheduleType(ScheduleType.ONCE).runAt(LocalDateTime.now(ZoneOffset.UTC))
                .status(JobStatus.ACTIVE).build();
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job));
        UpdateJobRequest request = new UpdateJobRequest();
        request.setName("j2");
        request.setType(JobType.API);
        request.setStatus(JobStatus.ACTIVE);
        request.setScheduleExpression("0 * * * * *");

        assertThrows(IllegalArgumentException.class, () -> service.updateJob(9L, request));
        verify(jobRepository, never()).save(any());
    }

    @Test
    void cancelTerminalJobIsRejected() {
        Job job = Job.builder().id(9L).name("j").type(JobType.API)
                .status(JobStatus.COMPLETED).build();
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job));

        assertThrows(IllegalStateException.class, () -> service.cancelJob(9L));
        verify(jobRunRepository, never()).findByJobIdAndStatus(any(), any());
    }

    @Test
    void intervalJobCreationPersistsScheduleAndInitialCursor() {
        stubSaves(9L);
        CreateJobRequest request = base();
        request.setScheduleType(ScheduleType.INTERVAL);
        request.setIntervalValue(15);
        request.setIntervalUnit(IntervalUnit.MINUTES);

        JobResponse response = service.createJob(request);

        assertEquals(ScheduleType.INTERVAL, response.getScheduleType());
        assertEquals(Integer.valueOf(15), response.getIntervalValue());
        assertEquals(IntervalUnit.MINUTES, response.getIntervalUnit());
        assertNull(response.getScheduleExpression());
        assertNull(response.getRunAt());
        assertNotNull(response.getLastSlotAt());
        assertNotNull(response.getNextRunAt());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        assertTrue(response.getNextRunAt().isAfter(now.plusMinutes(14)));
        assertTrue(response.getNextRunAt().isBefore(now.plusMinutes(16)));
        verify(jobRunRepository, never()).save(any());
    }

    @Test
    void intervalFieldsInferIntervalScheduleType() {
        stubSaves(9L);
        CreateJobRequest request = base();
        request.setIntervalValue(30);
        request.setIntervalUnit(IntervalUnit.SECONDS);

        JobResponse response = service.createJob(request);

        assertEquals(ScheduleType.INTERVAL, response.getScheduleType());
        assertNotNull(response.getNextRunAt());
        verify(jobRunRepository, never()).save(any());
    }

    @Test
    void intervalJobRequiresValueAndUnit() {
        CreateJobRequest missingUnit = base();
        missingUnit.setScheduleType(ScheduleType.INTERVAL);
        missingUnit.setIntervalValue(5);
        assertThrows(IllegalArgumentException.class, () -> service.createJob(missingUnit));

        CreateJobRequest zeroValue = base();
        zeroValue.setScheduleType(ScheduleType.INTERVAL);
        zeroValue.setIntervalValue(0);
        zeroValue.setIntervalUnit(IntervalUnit.MINUTES);
        assertThrows(IllegalArgumentException.class, () -> service.createJob(zeroValue));

        verify(jobRepository, never()).save(any());
    }

    @Test
    void intervalJobRejectsCronExpressionAndOnceFields() {
        CreateJobRequest withExpression = base();
        withExpression.setScheduleType(ScheduleType.INTERVAL);
        withExpression.setScheduleExpression("0 * * * * *");
        withExpression.setIntervalValue(5);
        withExpression.setIntervalUnit(IntervalUnit.MINUTES);
        assertThrows(IllegalArgumentException.class, () -> service.createJob(withExpression));

        CreateJobRequest withRunAt = base();
        withRunAt.setScheduleType(ScheduleType.INTERVAL);
        withRunAt.setIntervalValue(5);
        withRunAt.setIntervalUnit(IntervalUnit.MINUTES);
        withRunAt.setRunAt(Instant.now().plusSeconds(60));
        assertThrows(IllegalArgumentException.class, () -> service.createJob(withRunAt));

        verify(jobRepository, never()).save(any());
    }

    @Test
    void cronJobRejectsIntervalFields() {
        CreateJobRequest request = base();
        request.setScheduleType(ScheduleType.CRON);
        request.setScheduleExpression("0 * * * * *");
        request.setIntervalValue(5);
        request.setIntervalUnit(IntervalUnit.MINUTES);

        assertThrows(IllegalArgumentException.class, () -> service.createJob(request));
        verify(jobRepository, never()).save(any());
    }

    @Test
    void cronJobCreationStoresNextRunAtAndCursor() {
        stubSaves(9L);
        CreateJobRequest request = base();
        request.setScheduleExpression("0 */5 * * * *");

        JobResponse response = service.createJob(request);

        assertNotNull(response.getLastSlotAt());
        assertNotNull(response.getNextRunAt());
        assertTrue(response.getNextRunAt().isBefore(
                LocalDateTime.now(ZoneOffset.UTC).plusMinutes(6)));
        assertFalse(response.getNextRunAt().isBefore(
                LocalDateTime.now(ZoneOffset.UTC)));
    }

    @Test
    void misfirePolicyIsValidatedAndRunOnceNormalized() {
        stubSaves(9L);
        CreateJobRequest valid = base();
        valid.setScheduleType(ScheduleType.ONCE);
        valid.setMisfirePolicy("run_once");
        assertEquals("LATEST_ONLY", service.createJob(valid).getMisfirePolicy());

        CreateJobRequest invalid = base();
        invalid.setScheduleType(ScheduleType.ONCE);
        invalid.setMisfirePolicy("FULL_CATCH_UP");
        assertThrows(IllegalArgumentException.class, () -> service.createJob(invalid));
    }

    @Test
    void updateIntervalJobRecalculatesCursorAndGeneration() {
        Job job = Job.builder().id(9L).name("j").type(JobType.API)
                .scheduleType(ScheduleType.INTERVAL)
                .intervalValue(5).intervalUnit(IntervalUnit.MINUTES)
                .status(JobStatus.ACTIVE).scheduleGeneration(2L)
                .lastSlotAt(LocalDateTime.now(ZoneOffset.UTC).minusHours(1))
                .nextRunAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(55))
                .build();
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job));
        when(jobRepository.save(any(Job.class))).thenAnswer(i -> i.getArgument(0));
        UpdateJobRequest request = new UpdateJobRequest();
        request.setName("j");
        request.setType(JobType.API);
        request.setStatus(JobStatus.ACTIVE);
        request.setIntervalValue(10);
        request.setIntervalUnit(IntervalUnit.HOURS);

        JobResponse response = service.updateJob(9L, request);

        assertEquals(Integer.valueOf(10), response.getIntervalValue());
        assertEquals(IntervalUnit.HOURS, response.getIntervalUnit());
        assertEquals(3L, job.getScheduleGeneration());
        assertTrue(job.getLastSlotAt().isAfter(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1)));
        assertTrue(job.getNextRunAt().isAfter(LocalDateTime.now(ZoneOffset.UTC).plusHours(9)));
    }

    @Test
    void updateIntervalJobRejectsCronExpressionAndMissingFields() {
        Job job = Job.builder().id(9L).name("j").type(JobType.API)
                .scheduleType(ScheduleType.INTERVAL)
                .intervalValue(5).intervalUnit(IntervalUnit.MINUTES)
                .status(JobStatus.ACTIVE).build();
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job));

        UpdateJobRequest withExpression = new UpdateJobRequest();
        withExpression.setName("j");
        withExpression.setType(JobType.API);
        withExpression.setStatus(JobStatus.ACTIVE);
        withExpression.setScheduleExpression("0 * * * * *");
        withExpression.setIntervalValue(5);
        withExpression.setIntervalUnit(IntervalUnit.MINUTES);
        assertThrows(IllegalArgumentException.class, () -> service.updateJob(9L, withExpression));

        UpdateJobRequest missingFields = new UpdateJobRequest();
        missingFields.setName("j");
        missingFields.setType(JobType.API);
        missingFields.setStatus(JobStatus.ACTIVE);
        assertThrows(IllegalArgumentException.class, () -> service.updateJob(9L, missingFields));
        verify(jobRepository, never()).save(any());
    }

    @Test
    void updateCronScheduleOrTimezoneRecalculatesNextRunAndGeneration() {
        Job job = Job.builder().id(9L).name("j").type(JobType.API)
                .scheduleType(ScheduleType.CRON).scheduleExpression("0 * * * * *")
                .timezone("UTC").status(JobStatus.ACTIVE).scheduleGeneration(0L)
                .lastSlotAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(2))
                .nextRunAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1))
                .build();
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job));
        when(jobRepository.save(any(Job.class))).thenAnswer(i -> i.getArgument(0));
        UpdateJobRequest request = new UpdateJobRequest();
        request.setName("j");
        request.setType(JobType.API);
        request.setStatus(JobStatus.ACTIVE);
        request.setScheduleExpression("0 0 0 1 1 *");

        service.updateJob(9L, request);

        assertEquals(1L, job.getScheduleGeneration());
        assertTrue(job.getLastSlotAt().isAfter(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1)));
        assertTrue(job.getNextRunAt().isAfter(LocalDateTime.now(ZoneOffset.UTC)));
    }

    @Test
    void resumeTerminalJobIsRejected() {
        Job job = Job.builder().id(9L).name("j").type(JobType.API)
                .scheduleType(ScheduleType.CRON).scheduleExpression("0 * * * * *")
                .status(JobStatus.COMPLETED).build();
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job));

        assertThrows(IllegalStateException.class, () -> service.resumeJob(9L));
        verify(jobRepository, never()).save(any());
    }

    @Test
    void resumePausedRecurringJobRebasesCursorToNow() {
        Job job = Job.builder().id(9L).name("j").type(JobType.API)
                .scheduleType(ScheduleType.CRON).scheduleExpression("0 * * * * *")
                .timezone("UTC").status(JobStatus.PAUSED).scheduleGeneration(4L)
                .lastSlotAt(LocalDateTime.now(ZoneOffset.UTC).minusHours(2))
                .nextRunAt(LocalDateTime.now(ZoneOffset.UTC).minusHours(2))
                .build();
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job));
        when(jobRepository.save(any(Job.class))).thenAnswer(i -> i.getArgument(0));

        JobResponse response = service.resumeJob(9L);

        assertEquals(JobStatus.ACTIVE, response.getStatus());
        assertEquals(5L, job.getScheduleGeneration());
        assertTrue(job.getLastSlotAt().isAfter(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1)));
        assertTrue(job.getNextRunAt().isAfter(LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1)));
    }
}
