package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.ExecutionTrendBucketResponse;
import com.samruddhi.scheduler.dto.JobHealthSummaryResponse;
import com.samruddhi.scheduler.dto.LongRunningRunResponse;
import com.samruddhi.scheduler.dto.MonitoringSummaryResponse;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerStatus;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.repository.WorkerRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;

@Service
public class MonitoringService {

    private static final long HOUR_MS = 3_600_000L;
    private static final long DAY_MS = 86_400_000L;
    private static final long DEFAULT_WINDOW_MS = 24 * HOUR_MS;
    private static final long MAX_WINDOW_MS = 30 * DAY_MS;

    private final JobRepository jobRepository;
    private final JobRunRepository runRepository;
    private final WorkerRepository workerRepository;
    private final String dispatchMode;

    public MonitoringService(JobRepository jobRepository, JobRunRepository runRepository,
                             WorkerRepository workerRepository,
                             @Value("${dispatch.mode:legacy}") String dispatchMode) {
        this.jobRepository = jobRepository;
        this.runRepository = runRepository;
        this.workerRepository = workerRepository;
        this.dispatchMode = dispatchMode == null ? "legacy" : dispatchMode.toLowerCase();
    }

    @Transactional(readOnly = true)
    public MonitoringSummaryResponse summary() {
        Map<String, Long> jobsByStatus = new TreeMap<>();
        for (JobStatus s : JobStatus.values()) jobsByStatus.put(s.name(), jobRepository.countByStatus(s));
        Map<String, Long> runsByStatus = new TreeMap<>();
        for (RunStatus s : RunStatus.values()) runsByStatus.put(s.name(), runRepository.countByStatus(s));

        LocalDateTime now = LocalDateTime.now();
        long oldestDueAge = runRepository.oldestDueActiveAt(RunStatus.QUEUED, now, JobStatus.ACTIVE)
                .map(oldest -> Math.max(0, Duration.between(oldest, now).getSeconds()))
                .orElse(0L);
        long maxHeartbeatAge = workerRepository.findByStatus(WorkerStatus.ACTIVE).stream()
                .map(Worker::getLastHeartbeat).filter(Objects::nonNull)
                .map(hb -> Math.max(0, Duration.between(hb, LocalDateTime.now()).getSeconds()))
                .max(Long::compare).orElse(0L);

        long queued = runsByStatus.getOrDefault(RunStatus.QUEUED.name(), 0L);
        long pending = runRepository.countByStatusAndAttemptCount(RunStatus.QUEUED, 0);

        return MonitoringSummaryResponse.builder()
                .jobsTotal(jobRepository.count())
                .jobsByStatus(jobsByStatus)
                .runsByStatus(runsByStatus)
                .queuedRuns(queued)
                .pendingRuns(pending)
                .retryingRuns(Math.max(0, queued - pending))
                .runningRuns(runsByStatus.getOrDefault(RunStatus.RUNNING.name(), 0L))
                .oldestDueAgeSeconds(oldestDueAge)
                .workersActive(workerRepository.countByStatus(WorkerStatus.ACTIVE))
                .workersInactive(workerRepository.countByStatus(WorkerStatus.INACTIVE))
                .workersDraining(workerRepository.countByStatus(WorkerStatus.DRAINING))
                .workersOffline(workerRepository.countByStatus(WorkerStatus.OFFLINE))
                .deadLetteredRuns(runRepository.countByDeadLetteredAtIsNotNull())
                .maxHeartbeatAgeSeconds(maxHeartbeatAge)
                .serverTime(LocalDateTime.now())
                .uptimeMillis(ManagementFactory.getRuntimeMXBean().getUptime())
                .dispatchMode(dispatchMode)
                .build();
    }

    @Transactional(readOnly = true)
    public List<ExecutionTrendBucketResponse> executions(String window) {
        long windowMs = parseWindowMs(window);
        LocalDateTime end = LocalDateTime.now();
        LocalDateTime start = end.minus(Duration.ofMillis(windowMs));

        // Completed runs inside [start, end], grouped by completion hour.
        List<Object[]> buckets = runRepository.findTrendBuckets(start, end);

        Map<String, ExecutionTrendBucketResponse> bucketMap = buckets.stream()
                .collect(Collectors.toMap(
                    obj -> (String) obj[0],
                    obj -> ExecutionTrendBucketResponse.builder()
                        .key((String) obj[0])
                        .ok(toLong(obj[1]))
                        .bad(toLong(obj[2]))
                        .warn(toLong(obj[3]))
                        .build(),
                    (a, b) -> ExecutionTrendBucketResponse.builder()
                        .key(a.key)
                        .ok(a.ok + b.ok)
                        .bad(a.bad + b.bad)
                        .warn(a.warn + b.warn)
                        .build()
                ));

        return bucketMap.values().stream().sorted(
            Comparator.comparing(ExecutionTrendBucketResponse::getKey)
        ).collect(Collectors.toList());
    }

    /**
     * Supported windows: a positive integer followed by {@code h} (hours) or
     * {@code d} (days), capped at 30 days. Anything else falls back to 24h.
     */
    static long parseWindowMs(String window) {
        if (window == null || window.isBlank()) return DEFAULT_WINDOW_MS;
        String trimmed = window.trim().toLowerCase();
        long unit;
        if (trimmed.endsWith("h")) {
            unit = HOUR_MS;
        } else if (trimmed.endsWith("d")) {
            unit = DAY_MS;
        } else {
            return DEFAULT_WINDOW_MS;
        }
        try {
            long amount = Long.parseLong(trimmed.substring(0, trimmed.length() - 1));
            if (amount < 1 || amount > 3650) return DEFAULT_WINDOW_MS;
            long ms = amount * unit;
            return ms > MAX_WINDOW_MS ? DEFAULT_WINDOW_MS : ms;
        } catch (NumberFormatException | ArithmeticException e) {
            return DEFAULT_WINDOW_MS;
        }
    }

    private static long toLong(Object value) {
        return value == null ? 0L : ((Number) value).longValue();
    }

    @Transactional(readOnly = true)
    public List<JobHealthSummaryResponse> jobs() {
        // Get job execution counts and health metrics
        List<Object[]> jobStats = runRepository.jobHealthSummary();

        return jobStats.stream().map(obj -> {
            long jobId = toLong(obj[0]);
            String jobName = (String) obj[1];
            long executionCount = toLong(obj[2]);
            long successCount = toLong(obj[3]);
            long failureCount = toLong(obj[4]);
            double successRate = executionCount > 0 ? (double) successCount / executionCount * 100 : 0;
            double failureRate = executionCount > 0 ? (double) failureCount / executionCount * 100 : 0;
            long averageDurationMs = obj[5] == null
                    ? 0L : Math.round(((Number) obj[5]).doubleValue());
            long longRunningCount = toLong(obj[6]);

            return JobHealthSummaryResponse.builder()
                .jobId(jobId)
                .jobName(jobName)
                .executionCount(executionCount)
                .successCount(successCount)
                .failureCount(failureCount)
                .successRate(successRate)
                .failureRate(failureRate)
                .averageDurationMs(averageDurationMs)
                .longRunningCount(longRunningCount)
                .build();
        }).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<LongRunningRunResponse> longRunning(long thresholdMs) {
        long safeThreshold = Math.max(0L, thresholdMs);
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime cutoff = now.minus(Duration.ofMillis(safeThreshold));
        return runRepository.findLongRunningRuns(cutoff).stream()
            .map(run -> {
                Long elapsed = run.getStartedAt() != null
                        ? Math.max(0L, Duration.between(run.getStartedAt(), now).toMillis())
                        : run.getDurationMs();
                return LongRunningRunResponse.builder()
                    .runId(run.getId())
                    .jobName(run.getJob() != null ? run.getJob().getName() : null)
                    .status(run.getStatus().name())
                    .workerId(run.getOwnerWorker() != null ? run.getOwnerWorker().getId() : null)
                    .startedAt(run.getStartedAt() != null ? run.getStartedAt().toString() : null)
                    .elapsedDurationMs(elapsed)
                    .thresholdMs(safeThreshold)
                    .build();
            })
            .collect(Collectors.toList());
    }
}
