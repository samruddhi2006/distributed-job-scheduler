package com.samruddhi.scheduler.service;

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
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Read-only aggregates for the dashboard; indexed counts, no table scans. */
@Service
public class MonitoringService {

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

        long oldestDueAge = runRepository.oldestQueuedAt(RunStatus.QUEUED)
                .map(oldest -> Math.max(0, Duration.between(oldest, LocalDateTime.now()).getSeconds()))
                .orElse(0L);
        long maxHeartbeatAge = workerRepository.findByStatus(WorkerStatus.ACTIVE).stream()
                .map(Worker::getLastHeartbeat).filter(Objects::nonNull)
                .map(hb -> Math.max(0, Duration.between(hb, LocalDateTime.now()).getSeconds()))
                .max(Long::compare).orElse(0L);

        return MonitoringSummaryResponse.builder()
                .jobsTotal(jobRepository.count())
                .jobsByStatus(jobsByStatus)
                .runsByStatus(runsByStatus)
                .queuedRuns(runsByStatus.getOrDefault(RunStatus.QUEUED.name(), 0L))
                .runningRuns(runsByStatus.getOrDefault(RunStatus.RUNNING.name(), 0L))
                .oldestDueAgeSeconds(oldestDueAge)
                .workersActive(workerRepository.countByStatus(WorkerStatus.ACTIVE))
                .workersInactive(workerRepository.countByStatus(WorkerStatus.INACTIVE))
                .workersOffline(workerRepository.countByStatus(WorkerStatus.OFFLINE))
                .maxHeartbeatAgeSeconds(maxHeartbeatAge)
                .serverTime(LocalDateTime.now())
                .uptimeMillis(ManagementFactory.getRuntimeMXBean().getUptime())
                .dispatchMode(dispatchMode)
                .build();
    }
}
