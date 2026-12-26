package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.client.WorkerClient;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.exception.WorkerCommunicationException;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.service.JobRunService;
import com.samruddhi.scheduler.service.LeaseClaimService;
import com.samruddhi.scheduler.service.WorkerSelectionService;
import com.samruddhi.scheduler.service.WorkerService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DueRunDispatcherTest {

    @Mock JobRunRepository runRepository;
    @Mock JobRunService jobRunService;
    @Mock LeaseClaimService claimService;
    @Mock WorkerSelectionService selectionService;
    @Mock WorkerService workerService;
    @Mock WorkerClient workerClient;
    @Mock com.samruddhi.scheduler.metrics.SchedulerMetrics metrics;

    @InjectMocks DueRunDispatcher dispatcher;

    private Job job(boolean allowOverlap) {
        return Job.builder().id(9L).name("j").type(JobType.API)
                .scheduleExpression("0 * * * * *").status(JobStatus.ACTIVE)
                .allowOverlap(allowOverlap).maxRetries(3).build();
    }

    private JobRun run(Job job) {
        JobRun r = JobRun.builder().id(1L).occurrenceKey("cron:UTC:20261013T000000")
                .status(RunStatus.QUEUED).attemptCount(0).maxAttempts(4).build();
        r.setJob(job);
        return r;
    }

    @Test
    void defersWhenOverlapClaimLosesRace() {
        // Overlap is enforced atomically inside claimDueRunForJob; the
        // dispatcher performs no racy pre-check, so an overlap loss surfaces
        // as an empty claim without touching worker selection or dispatch.
        JobRun r = run(job(false));
        when(runRepository.findRunWithJob(1L)).thenReturn(Optional.of(r));
        var selected = com.samruddhi.scheduler.dto.WorkerResponse.builder().id(7L).workerName("w").build();
        when(selectionService.selectWorker(any(), any())).thenReturn(selected);
        when(workerService.getWorkerEntityById(7L)).thenReturn(Worker.builder().id(7L).workerName("w").build());
        when(claimService.claimDueRunForJob(eq(9L), eq(1L), any(), eq(true))).thenReturn(Optional.empty());
        assertFalse(dispatcher.dispatchDueRun(1L));
        verifyNoInteractions(workerClient, jobRunService);
    }

    @Test
    void passesAllowOverlapFlagIntoClaim() {
        JobRun r = run(job(false));
        when(runRepository.findRunWithJob(1L)).thenReturn(Optional.of(r));
        var selected = com.samruddhi.scheduler.dto.WorkerResponse.builder().id(7L).workerName("w").build();
        when(selectionService.selectWorker(any(), any())).thenReturn(selected);
        when(workerService.getWorkerEntityById(7L)).thenReturn(Worker.builder().id(7L).workerName("w").build());
        when(claimService.claimDueRunForJob(eq(9L), eq(1L), any(), eq(true))).thenReturn(Optional.empty());
        assertFalse(dispatcher.dispatchDueRun(1L));
        verify(claimService).claimDueRunForJob(eq(9L), eq(1L), any(), eq(true));
    }

    @Test
    void skipsRunsOfInactiveJobsWithoutBurningAttempts() {
        Job paused = job(true);
        paused.setStatus(JobStatus.PAUSED);
        JobRun r = run(paused);
        when(runRepository.findRunWithJob(1L)).thenReturn(Optional.of(r));
        assertFalse(dispatcher.dispatchDueRun(1L));
        verifyNoInteractions(selectionService, claimService, workerClient, jobRunService);
    }

    @Test
    void leavesQueuedWhenNoWorker() {
        JobRun r = run(job(true));
        when(runRepository.findRunWithJob(1L)).thenReturn(Optional.of(r));
        when(selectionService.selectWorker(any(), any())).thenThrow(new IllegalStateException("none"));
        assertFalse(dispatcher.dispatchDueRun(1L));
        verifyNoInteractions(claimService, workerClient);
    }

    @Test
    void lostClaimRaceSkipsDispatch() {
        JobRun r = run(job(true));
        when(runRepository.findRunWithJob(1L)).thenReturn(Optional.of(r));
        var selected = com.samruddhi.scheduler.dto.WorkerResponse.builder().id(7L).workerName("w").build();
        when(selectionService.selectWorker(any(), any())).thenReturn(selected);
        when(workerService.getWorkerEntityById(7L)).thenReturn(Worker.builder().id(7L).workerName("w").build());
        when(claimService.claimDueRunForJob(eq(9L), eq(1L), any(), anyBoolean())).thenReturn(Optional.empty());
        assertFalse(dispatcher.dispatchDueRun(1L));
        verifyNoInteractions(workerClient, jobRunService);
    }

    @Test
    void provenUnsentReleasesSlot() {
        JobRun r = run(job(true));
        when(runRepository.findRunWithJob(1L)).thenReturn(Optional.of(r));
        var selected = com.samruddhi.scheduler.dto.WorkerResponse.builder().id(7L).workerName("w").build();
        when(selectionService.selectWorker(any(), any())).thenReturn(selected);
        Worker w = Worker.builder().id(7L).workerName("w").build();
        when(workerService.getWorkerEntityById(7L)).thenReturn(w);
        var token = java.util.UUID.randomUUID();
        when(claimService.claimDueRunForJob(eq(9L), eq(1L), any(), anyBoolean()))
                .thenReturn(Optional.of(new LeaseClaimService.Claim(1L, token, 1L, 1)));
        when(workerClient.executeJob(any(), any()))
                .thenThrow(new WorkerCommunicationException("down", new ConnectException("refused")));
        assertFalse(dispatcher.dispatchDueRun(1L));
        verify(claimService).releaseUnsentClaim(1L, token);
        verifyNoInteractions(jobRunService);
    }

    @Test
    void ambiguousTimeoutLeavesRunForReconciler() {
        JobRun r = run(job(true));
        when(runRepository.findRunWithJob(1L)).thenReturn(Optional.of(r));
        var selected = com.samruddhi.scheduler.dto.WorkerResponse.builder().id(7L).workerName("w").build();
        when(selectionService.selectWorker(any(), any())).thenReturn(selected);
        Worker w = Worker.builder().id(7L).workerName("w").build();
        when(workerService.getWorkerEntityById(7L)).thenReturn(w);
        var token = java.util.UUID.randomUUID();
        when(claimService.claimDueRunForJob(eq(9L), eq(1L), any(), anyBoolean()))
                .thenReturn(Optional.of(new LeaseClaimService.Claim(1L, token, 1L, 1)));
        when(workerClient.executeJob(any(), any()))
                .thenThrow(new WorkerCommunicationException("timeout", new SocketTimeoutException("read timed out")));
        assertFalse(dispatcher.dispatchDueRun(1L));
        verify(claimService, never()).releaseUnsentClaim(anyLong(), any());
        verifyNoInteractions(jobRunService);
    }

    @Test
    void sendFailureClassification() {
        assertTrue(DueRunDispatcher.isProvenUnsent(
                new WorkerCommunicationException("x", new ConnectException())));
        assertTrue(DueRunDispatcher.isProvenUnsent(
                new WorkerCommunicationException("x", new java.net.UnknownHostException())));
        assertFalse(DueRunDispatcher.isProvenUnsent(
                new WorkerCommunicationException("x", new SocketTimeoutException())));
        assertFalse(DueRunDispatcher.isProvenUnsent(new WorkerCommunicationException("x")));
    }
}
