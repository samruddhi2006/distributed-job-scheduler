package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.service.JobDispatchService;
import com.samruddhi.scheduler.service.JobRunService;
import com.samruddhi.scheduler.service.WorkerSelectionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Guards the transaction-scoping invariant behind the durable stale-lease
 * storm (Phase 2 finding): {@code poll()} must NOT run inside one ambient
 * transaction, otherwise claims stay invisible to workers until the whole poll
 * loop commits and every attempt is rejected as stale. Same for
 * {@code DueRunDispatcher.dispatchDueRun}, which performs claim, HTTP send
 * and ack as separate transactions by design.
 */
@ExtendWith(MockitoExtension.class)
class RetryPollerScopeTest {

    @Mock JobRunService jobRunService;
    @Mock WorkerSelectionService workerSelectionService;
    @Mock JobDispatchService jobDispatchService;
    @Mock DueRunDispatcher dueRunDispatcher;
    @Mock JobRunRepository runRepository;
    @Mock com.samruddhi.scheduler.metrics.SchedulerMetrics metrics;

    @Test
    void pollerHasNoAmbientTransaction() throws Exception {
        Method poll = RetryPoller.class.getMethod("poll");
        assertNull(poll.getAnnotation(org.springframework.transaction.annotation.Transactional.class),
                "RetryPoller.poll must not be @Transactional: claims must commit before dispatch");
    }

    @Test
    void dispatcherHasNoAmbientTransaction() throws Exception {
        Method dispatch = DueRunDispatcher.class.getMethod("dispatchDueRun", Long.class);
        assertNull(dispatch.getAnnotation(org.springframework.transaction.annotation.Transactional.class),
                "dispatchDueRun must not be @Transactional: claim, send and ack need separate transactions");
    }

    private JobRun queuedRun() {
        Job job = Job.builder().id(9L).name("j").type(JobType.API)
                .scheduleExpression("0 * * * * *").status(JobStatus.ACTIVE).build();
        JobRun run = JobRun.builder().id(1L).occurrenceKey("k").status(RunStatus.QUEUED)
                .attemptCount(0).maxAttempts(4).nextAttemptAt(LocalDateTime.now().minusSeconds(1)).build();
        run.setJob(job);
        return run;
    }

    @Test
    void legacyBranchReloadsJobWithoutLazyProxy() {
        JobRun run = queuedRun();
        when(jobRunService.dueRetries(any(), anyInt())).thenReturn(List.of(run));
        when(runRepository.findRunWithJob(1L)).thenReturn(Optional.of(run));
        var selected = WorkerResponse.builder().id(7L).workerName("w").build();
        when(workerSelectionService.selectWorker()).thenReturn(selected);
        var poller = new RetryPoller(jobRunService, workerSelectionService, jobDispatchService,
                dueRunDispatcher, runRepository, metrics, "legacy", 50);

        poller.poll();

        verify(runRepository).findRunWithJob(1L);
        verify(jobDispatchService).dispatch(any(Job.class), eq(selected));
    }

    @Test
    void durableBranchDelegatesPerRun() {
        JobRun run = queuedRun();
        when(jobRunService.dueRetries(any(), anyInt())).thenReturn(List.of(run));
        var poller = new RetryPoller(jobRunService, workerSelectionService, jobDispatchService,
                dueRunDispatcher, runRepository, metrics, "durable", 50);

        poller.poll();

        verify(dueRunDispatcher).dispatchDueRun(1L);
        verify(jobDispatchService, never()).dispatch(any(), any());
    }

    @Test
    void pollLoopFailureIncrementsMetric() {
        when(jobRunService.dueRetries(any(), anyInt())).thenThrow(new RuntimeException("db down"));
        var poller = new RetryPoller(jobRunService, workerSelectionService, jobDispatchService,
                dueRunDispatcher, runRepository, metrics, "legacy", 50);

        poller.poll();

        verify(metrics).pollError();
    }
}
