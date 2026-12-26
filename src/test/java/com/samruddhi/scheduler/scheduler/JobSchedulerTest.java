package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.ScheduleType;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.service.JobDispatchService;
import com.samruddhi.scheduler.service.SchedulingService;
import com.samruddhi.scheduler.service.WorkerSelectionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Guards the single-dispatcher invariant (Phase 2 finding): in durable mode the
 * scheduler tick materializes runs but must NEVER dispatch them directly —
 * RetryPoller owns all dispatch. Two dispatching loops re-claim runs mid-flight
 * and workers reject every attempt as stale.
 */
@ExtendWith(MockitoExtension.class)
class JobSchedulerTest {

    @Mock JobRepository jobRepository;
    @Mock ScheduleEvaluator scheduleEvaluator;
    @Mock WorkerSelectionService workerSelectionService;
    @Mock JobDispatchService jobDispatchService;
    @Mock SchedulingService schedulingService;
    @Mock com.samruddhi.scheduler.metrics.SchedulerMetrics metrics;
    @Mock com.samruddhi.scheduler.repository.JobRunRepository runRepository;

    private JobScheduler scheduler(String mode) {
        return new JobScheduler(jobRepository, scheduleEvaluator, workerSelectionService,
                jobDispatchService, schedulingService, metrics, runRepository, mode, 20);
    }

    private Job job() {
        return Job.builder().id(9L).name("j").type(JobType.API)
                .scheduleExpression("0 * * * * *").status(JobStatus.ACTIVE).build();
    }

    private void givenDueJob() {
        when(jobRepository.findDueSchedulingCandidates(
                eq(JobStatus.ACTIVE),
                eq(List.of(ScheduleType.CRON, ScheduleType.INTERVAL)),
                any(LocalDateTime.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(job())));
    }

    private void givenEvaluatorDue() {
        when(scheduleEvaluator.isDue(any(Job.class))).thenReturn(true);
    }

    @Test
    void durableModeMaterializesButNeverDispatches() {
        givenDueJob();
        JobRun run = JobRun.builder().id(1L).occurrenceKey("k").status(RunStatus.QUEUED).build();
        when(schedulingService.ensureDueRun(9L)).thenReturn(Optional.of(run));
        var scheduler = scheduler("durable");

        scheduler.runScheduler();

        verify(schedulingService).ensureDueRun(9L);
        verifyNoInteractions(scheduleEvaluator);
        verify(jobDispatchService, never()).dispatch(any(), any());
        verify(workerSelectionService, never()).selectWorker();
        verifyNoMoreInteractions(jobDispatchService);
    }

    @Test
    void schedulerLoopFailureIncrementsMetric() {
        when(jobRepository.findDueSchedulingCandidates(any(), any(), any(), any()))
                .thenThrow(new RuntimeException("db down"));
        var scheduler = scheduler("legacy");

        scheduler.runScheduler();

        verify(metrics).pollError();
    }

    @Test
    void legacyModeDispatchesWithoutMaterializingRuns() {
        givenDueJob();
        givenEvaluatorDue();
        var selected = WorkerResponse.builder().id(7L).workerName("w").build();
        when(workerSelectionService.selectWorker()).thenReturn(selected);
        var scheduler = scheduler("legacy");

        scheduler.runScheduler();

        verify(jobDispatchService).dispatch(any(Job.class), eq(selected));
        verify(schedulingService, never()).ensureDueRun(anyLong());
    }

    @Test
    void shadowModeMaterializesYetExecutesLegacy() {
        givenDueJob();
        givenEvaluatorDue();
        JobRun run = JobRun.builder().id(1L).occurrenceKey("k").status(RunStatus.QUEUED).build();
        when(runRepository.countByJobIdAndStatus(9L, RunStatus.QUEUED)).thenReturn(0L);
        when(schedulingService.ensureDueRun(9L)).thenReturn(Optional.of(run));
        var selected = WorkerResponse.builder().id(7L).workerName("w").build();
        when(workerSelectionService.selectWorker()).thenReturn(selected);
        var scheduler = scheduler("shadow");

        scheduler.runScheduler();

        verify(schedulingService).ensureDueRun(9L);
        verify(jobDispatchService).dispatch(any(Job.class), eq(selected));
    }

    @Test
    void shadowModeCapsUnboundedQueuedBacklog() {
        givenDueJob();
        givenEvaluatorDue();
        when(runRepository.countByJobIdAndStatus(9L, RunStatus.QUEUED)).thenReturn(20L);
        var selected = WorkerResponse.builder().id(7L).workerName("w").build();
        when(workerSelectionService.selectWorker()).thenReturn(selected);
        var scheduler = scheduler("shadow");

        scheduler.runScheduler();

        // Full shadow backlog: no new row materialized, legacy still executes.
        verify(schedulingService, never()).ensureDueRun(anyLong());
        verify(jobDispatchService).dispatch(any(Job.class), any());
    }
}
