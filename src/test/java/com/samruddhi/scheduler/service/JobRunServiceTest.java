package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.AttemptStatus;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobAttempt;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.metrics.SchedulerMetrics;
import com.samruddhi.scheduler.repository.JobAttemptRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Regression test for the poisoned-transaction defect: when concurrent creators
 * race on UNIQUE(job_id, occurrence_key), the loser must get the winner's row
 * instead of failing with a broken persistence context.
 */
@ExtendWith(MockitoExtension.class)
class JobRunServiceTest {

    @Mock JobRunRepository runRepository;
    @Mock JobAttemptRepository attemptRepository;
    @Mock RetryPolicy retryPolicy;
    @Mock SchedulerMetrics metrics;

    @InjectMocks JobRunService service;

    private Job job() {
        return Job.builder().id(9L).name("j").build();
    }

    @Test
    void createsRunWhenAbsent() {
        when(runRepository.findByJobIdAndOccurrenceKey(9L, "k")).thenReturn(Optional.empty());
        JobRun created = JobRun.builder().id(1L).occurrenceKey("k").status(RunStatus.QUEUED).build();
        when(runRepository.saveAndFlush(any(JobRun.class))).thenReturn(created);

        JobRun result = service.getOrCreateRun(job(), "k", 4);

        assertEquals(1L, result.getId());
    }

    @Test
    void loserOfCreationRaceGetsWinnerRow() {
        when(runRepository.findByJobIdAndOccurrenceKey(9L, "k")).thenReturn(Optional.empty());
        when(runRepository.saveAndFlush(any(JobRun.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));
        JobRun winner = JobRun.builder().id(7L).occurrenceKey("k").status(RunStatus.QUEUED).build();
        // Second lookup (fresh transaction in production) finds the winner.
        when(runRepository.findByJobIdAndOccurrenceKey(9L, "k"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(winner));

        JobRun result = service.getOrCreateRun(job(), "k", 4);

        assertEquals(7L, result.getId());
    }

    @Test
    void legacyConsumeClearsDueDateButKeepsRow() {
        JobRun queued = JobRun.builder().id(1L).occurrenceKey("manual:x").status(RunStatus.QUEUED)
                .attemptCount(0).maxAttempts(4)
                .nextAttemptAt(java.time.LocalDateTime.now()).build();
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(queued));

        assertTrue(service.consumeLegacyDispatch(1L));

        ArgumentCaptor<JobRun> saved = ArgumentCaptor.forClass(JobRun.class);
        verify(runRepository).save(saved.capture());
        assertEquals(RunStatus.QUEUED, saved.getValue().getStatus());
        assertNull(saved.getValue().getNextAttemptAt());
    }

    @Test
    void legacyConsumeIsIdempotent() {
        JobRun running = JobRun.builder().id(1L).status(RunStatus.RUNNING).build();
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(running));

        assertFalse(service.consumeLegacyDispatch(1L));
        verify(runRepository, never()).save(any(JobRun.class));
    }

    @Test
    void returnsExistingWithoutInsert() {
        JobRun existing = JobRun.builder().id(3L).occurrenceKey("k").status(RunStatus.QUEUED).build();
        when(runRepository.findByJobIdAndOccurrenceKey(9L, "k")).thenReturn(Optional.of(existing));

        assertEquals(3L, service.getOrCreateRun(job(), "k", 4).getId());
        verify(runRepository, never()).saveAndFlush(any());
    }

    private JobRun runningRun(UUID token, long fencing, int attempts) {
        return JobRun.builder().id(1L).occurrenceKey("k").status(RunStatus.RUNNING)
                .attemptCount(attempts).maxAttempts(4).leaseToken(token).fencing(fencing)
                .cancelRequested(false).build();
    }

    private Worker worker() {
        return Worker.builder().id(7L).workerName("w").build();
    }

    @Test
    void ackRecordsSuccessAndCompletesRun() {
        UUID token = UUID.randomUUID();
        JobRun run = runningRun(token, 1L, 1);
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(run));

        service.recordAttemptResult(1L, worker(), token, 1L, 1, true, "ok", null);

        ArgumentCaptor<JobAttempt> attempt = ArgumentCaptor.forClass(JobAttempt.class);
        verify(attemptRepository).saveAndFlush(attempt.capture());
        assertEquals(AttemptStatus.SUCCEEDED, attempt.getValue().getStatus());
        assertEquals(Integer.valueOf(1), attempt.getValue().getAttemptNumber());
        ArgumentCaptor<JobRun> saved = ArgumentCaptor.forClass(JobRun.class);
        verify(runRepository).save(saved.capture());
        assertEquals(RunStatus.SUCCEEDED, saved.getValue().getStatus());
        assertNull(saved.getValue().getNextAttemptAt());
        verify(metrics).attemptSucceeded();
    }

    @Test
    void ackFailureRequeuesWithBackoff() {
        UUID token = UUID.randomUUID();
        JobRun run = runningRun(token, 1L, 1);
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(run));
        when(retryPolicy.getBaseDelaySeconds()).thenReturn(60L);
        when(retryPolicy.nextAttemptAt(1, 60L)).thenReturn(LocalDateTime.now().plusSeconds(60));

        service.recordAttemptResult(1L, worker(), token, 1L, 1, false, null, "boom");

        ArgumentCaptor<JobRun> saved = ArgumentCaptor.forClass(JobRun.class);
        verify(runRepository).save(saved.capture());
        assertEquals(RunStatus.QUEUED, saved.getValue().getStatus());
        assertNotNull(saved.getValue().getNextAttemptAt());
        assertNull(saved.getValue().getLeaseToken());
        verify(metrics).attemptFailed();
    }

    @Test
    void ackFailureHonorsPerJobRetryDelay() {
        UUID token = UUID.randomUUID();
        JobRun run = runningRun(token, 1L, 1);
        run.setJob(Job.builder().id(9L).name("j").retryDelaySeconds(5).build());
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(run));
        when(retryPolicy.nextAttemptAt(1, 5L)).thenReturn(LocalDateTime.now().plusSeconds(7));

        service.recordAttemptResult(1L, worker(), token, 1L, 1, false, null, "boom");

        verify(retryPolicy).nextAttemptAt(1, 5L);
        ArgumentCaptor<JobRun> saved = ArgumentCaptor.forClass(JobRun.class);
        verify(runRepository).save(saved.capture());
        assertEquals(RunStatus.QUEUED, saved.getValue().getStatus());
    }

    @Test
    void ackFailureExhaustsAttemptsToTerminal() {
        UUID token = UUID.randomUUID();
        JobRun run = runningRun(token, 3L, 3);
        run.setMaxAttempts(3);
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(run));

        service.recordAttemptResult(1L, worker(), token, 3L, 3, false, null, "boom");

        ArgumentCaptor<JobRun> saved = ArgumentCaptor.forClass(JobRun.class);
        verify(runRepository).save(saved.capture());
        assertEquals(RunStatus.FAILED, saved.getValue().getStatus());
        assertNull(saved.getValue().getNextAttemptAt());
    }

    @Test
    void staleFencingAckRecordsNothing() {
        UUID token = UUID.randomUUID();
        JobRun run = runningRun(token, 2L, 2);
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(run));

        service.recordAttemptResult(1L, worker(), token, 1L, 2, true, "late", null);

        verify(attemptRepository, never()).save(any());
        verify(runRepository, never()).save(any());
        verify(metrics).staleAckRejected();
    }

    @Test
    void staleTokenAckRecordsNothing() {
        JobRun run = runningRun(UUID.randomUUID(), 1L, 1);
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(run));

        service.recordAttemptResult(1L, worker(), UUID.randomUUID(), 1L, 1, true, "late", null);

        verify(attemptRepository, never()).save(any());
        verify(metrics).staleAckRejected();
    }

    @Test
    void ackOnTerminalRunIsRejected() {
        UUID token = UUID.randomUUID();
        JobRun run = runningRun(token, 1L, 1);
        run.setStatus(RunStatus.SUCCEEDED);
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(run));

        service.recordAttemptResult(1L, worker(), token, 1L, 1, true, "late", null);

        verify(attemptRepository, never()).save(any());
        verify(metrics).staleAckRejected();
    }

    @Test
    void duplicateAckIsIgnoredIdempotently() {
        UUID token = UUID.randomUUID();
        JobRun run = runningRun(token, 1L, 1);
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(run));
        when(attemptRepository.findByRunIdAndAttemptNumber(1L, 1))
                .thenReturn(Optional.of(JobAttempt.builder().attemptNumber(1).build()));

        service.recordAttemptResult(1L, worker(), token, 1L, 1, true, "again", null);

        verify(attemptRepository, never()).save(any());
        verify(runRepository, never()).save(any());
        verify(metrics).staleAckRejected();
    }

    @Test
    void cancelRequestedAckConvergesToCancelled() {
        UUID token = UUID.randomUUID();
        JobRun run = runningRun(token, 1L, 1);
        run.setCancelRequested(true);
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(run));
        when(attemptRepository.findByRunIdAndAttemptNumber(1L, 1)).thenReturn(Optional.empty());

        // Even a successful execution converges to CANCELLED, but the attempt
        // row is still recorded so history shows what actually happened.
        service.recordAttemptResult(1L, worker(), token, 1L, 1, true, "done", null);

        verify(attemptRepository).saveAndFlush(any(JobAttempt.class));
        ArgumentCaptor<JobRun> saved = ArgumentCaptor.forClass(JobRun.class);
        verify(runRepository).save(saved.capture());
        assertEquals(RunStatus.CANCELLED, saved.getValue().getStatus());
        assertNull(saved.getValue().getNextAttemptAt());
    }

    @Test
    void constraintRaceOnInsertIsIdempotent() {
        UUID token = UUID.randomUUID();
        JobRun run = runningRun(token, 1L, 1);
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(run));
        when(attemptRepository.findByRunIdAndAttemptNumber(1L, 1)).thenReturn(Optional.empty());
        when(attemptRepository.saveAndFlush(any(JobAttempt.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key (run, attempt)"));

        // A concurrent duplicate delivery won the INSERT race: no 500, no
        // state change, run stays exactly as it was.
        assertDoesNotThrow(() ->
                service.recordAttemptResult(1L, worker(), token, 1L, 1, true, "ok", null));
        verify(runRepository, never()).save(any(JobRun.class));
        verify(metrics).staleAckRejected();
    }

    @Test
    void missingRunThrows() {
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.empty());
        assertThrows(IllegalStateException.class, () ->
                service.recordAttemptResult(1L, worker(), UUID.randomUUID(), 1L, 1, true, null, null));
    }
}
