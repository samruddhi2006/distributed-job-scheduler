package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.ExecutionTrendBucketResponse;
import com.samruddhi.scheduler.dto.JobHealthSummaryResponse;
import com.samruddhi.scheduler.dto.MonitoringSummaryResponse;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerStatus;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.repository.WorkerRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MonitoringServiceTest {

    @Mock JobRepository jobRepository;
    @Mock JobRunRepository runRepository;
    @Mock WorkerRepository workerRepository;

    private MonitoringService service() {
        return new MonitoringService(jobRepository, runRepository, workerRepository, "DURABLE");
    }

    @Test
    void parseWindowSupportsHoursAndDaysWithSafeFallback() {
        assertEquals(3_600_000L, MonitoringService.parseWindowMs("1h"));
        assertEquals(21_600_000L, MonitoringService.parseWindowMs("6H"));
        assertEquals(86_400_000L, MonitoringService.parseWindowMs("24h"));
        assertEquals(7 * 86_400_000L, MonitoringService.parseWindowMs("7d"));
        assertEquals(30 * 86_400_000L, MonitoringService.parseWindowMs("30d"));

        long fallback = 86_400_000L;
        assertEquals(fallback, MonitoringService.parseWindowMs(null));
        assertEquals(fallback, MonitoringService.parseWindowMs("  "));
        assertEquals(fallback, MonitoringService.parseWindowMs("banana"));
        assertEquals(fallback, MonitoringService.parseWindowMs("5m"));
        assertEquals(fallback, MonitoringService.parseWindowMs("0h"));
        assertEquals(fallback, MonitoringService.parseWindowMs("31d"));
    }

    @Test
    void summaryReportsDurableCountsAndDeadLetters() {
        when(jobRepository.count()).thenReturn(4L);
        when(jobRepository.countByStatus(any(JobStatus.class))).thenAnswer(inv ->
                inv.getArgument(0) == JobStatus.ACTIVE ? 2L : 0L);
        when(runRepository.countByStatus(any(RunStatus.class))).thenAnswer(inv ->
                switch ((RunStatus) inv.getArgument(0)) {
                    case QUEUED -> 5L;
                    case RUNNING -> 1L;
                    case SUCCEEDED -> 7L;
                    default -> 0L;
                });
        when(runRepository.oldestDueActiveAt(eq(RunStatus.QUEUED), any(LocalDateTime.class), eq(JobStatus.ACTIVE)))
                .thenReturn(Optional.of(LocalDateTime.now().minusSeconds(30)));
        when(runRepository.countByStatusAndAttemptCount(RunStatus.QUEUED, 0)).thenReturn(2L);
        when(runRepository.countByDeadLetteredAtIsNotNull()).thenReturn(3L);
        when(workerRepository.findByStatus(WorkerStatus.ACTIVE)).thenReturn(List.of(
                Worker.builder().id(1L).workerName("w1").host("h").status(WorkerStatus.ACTIVE)
                        .lastHeartbeat(LocalDateTime.now().minusSeconds(10)).build()));
        when(workerRepository.countByStatus(any(WorkerStatus.class))).thenAnswer(inv -> {
            WorkerStatus status = inv.getArgument(0);
            return status == WorkerStatus.ACTIVE ? 1L : status == WorkerStatus.DRAINING ? 2L : 0L;
        });
        MonitoringSummaryResponse s = service().summary();

        assertEquals(4, s.getJobsTotal());
        assertEquals(2, s.getJobsByStatus().get("ACTIVE"));
        assertEquals(5, s.getRunsByStatus().get("QUEUED"));
        assertEquals(7, s.getRunsByStatus().get("SUCCEEDED"));
        assertEquals(5, s.getQueuedRuns());
        assertEquals(2, s.getPendingRuns());
        assertEquals(3, s.getRetryingRuns());
        assertEquals(1, s.getRunningRuns());
        assertEquals(3, s.getDeadLetteredRuns());
        assertEquals(1, s.getWorkersActive());
        assertEquals(2, s.getWorkersDraining());
        assertTrue(s.getOldestDueAgeSeconds() >= 25 && s.getOldestDueAgeSeconds() <= 60);
        assertTrue(s.getMaxHeartbeatAgeSeconds() >= 5 && s.getMaxHeartbeatAgeSeconds() <= 60);
        assertEquals("durable", s.getDispatchMode());
    }

    @Test
    void executionsMergesBucketsAndSortsByKey() {
        when(runRepository.findTrendBuckets(any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(List.<Object[]>of(
                        new Object[]{"2026-12-22T10", 2L, 1L, 0L},
                        new Object[]{"2026-12-22T09", 1L, null, 3L},
                        new Object[]{"2026-12-22T10", 1L, 2L, 1L}));

        List<ExecutionTrendBucketResponse> result = service().executions("24h");

        assertEquals(2, result.size());
        assertEquals("2026-12-22T09", result.get(0).getKey());
        assertEquals(1, result.get(0).getOk());
        assertEquals(0, result.get(0).getBad());
        assertEquals(3, result.get(0).getWarn());
        assertEquals("2026-12-22T10", result.get(1).getKey());
        assertEquals(3, result.get(1).getOk());
        assertEquals(3, result.get(1).getBad());
        assertEquals(1, result.get(1).getWarn());
    }

    @Test
    void jobsRoundsAverageDurationAndComputesRates() {
        when(runRepository.jobHealthSummary()).thenReturn(List.<Object[]>of(
                new Object[]{4L, "nightly", 10L, 8L, 2L, 1500.6, 1L}));

        List<JobHealthSummaryResponse> result = service().jobs();

        assertEquals(1, result.size());
        JobHealthSummaryResponse row = result.get(0);
        assertEquals(4, row.getJobId());
        assertEquals("nightly", row.getJobName());
        assertEquals(10, row.getExecutionCount());
        assertEquals(80.0, row.getSuccessRate(), 0.001);
        assertEquals(20.0, row.getFailureRate(), 0.001);
        assertEquals(1501, row.getAverageDurationMs());
        assertEquals(1, row.getLongRunningCount());
    }
}
