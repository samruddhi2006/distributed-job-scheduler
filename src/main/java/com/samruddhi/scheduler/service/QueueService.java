package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.JobRunResponse;
import com.samruddhi.scheduler.dto.PaginatedResponse;
import com.samruddhi.scheduler.dto.QueueJobSummary;
import com.samruddhi.scheduler.dto.QueueSummaryResponse;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.WorkerStatus;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.repository.WorkerRepository;
import com.samruddhi.scheduler.scheduler.DispatchWorkPool;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** Read-only queue visibility and ordered run listing. */
@Service
public class QueueService {

    static final int MAX_PAGE_SIZE = 100;
    static final int MAX_JOB_BACKLOG_ROWS = 100;

    private final JobRunRepository runRepository;
    private final WorkerRepository workerRepository;
    private final RunOpsService runOpsService;
    private final DispatchWorkPool dispatchPool;

    public QueueService(JobRunRepository runRepository, WorkerRepository workerRepository,
                        RunOpsService runOpsService, DispatchWorkPool dispatchPool) {
        this.runRepository = runRepository;
        this.workerRepository = workerRepository;
        this.runOpsService = runOpsService;
        this.dispatchPool = dispatchPool;
    }

    @Transactional(readOnly = true)
    public QueueSummaryResponse summary() {
        LocalDateTime now = LocalDateTime.now();
        long queued = runRepository.countByStatus(RunStatus.QUEUED);
        long pending = runRepository.countByStatusAndAttemptCount(RunStatus.QUEUED, 0);
        long due = runRepository.countRunnableDue(RunStatus.QUEUED, now, JobStatus.ACTIVE);
        long blocked = runRepository.countQueueBlockedByJob(RunStatus.QUEUED, JobStatus.ACTIVE);
        long delayed = Math.max(0, queued - due - blocked);
        long oldestDueAge = runRepository.oldestDueActiveAt(RunStatus.QUEUED, now, JobStatus.ACTIVE)
                .map(oldest -> Math.max(0, Duration.between(oldest, now).getSeconds()))
                .orElse(0L);

        List<QueueJobSummary> jobs = new ArrayList<>();
        for (Object[] row : runRepository.summarizeQueuedByJob(
                RunStatus.QUEUED, PageRequest.of(0, MAX_JOB_BACKLOG_ROWS))) {
            Long jobId = ((Number) row[0]).longValue();
            String jobName = (String) row[1];
            JobStatus jobStatus = (JobStatus) row[2];
            Integer priority = row[3] == null ? null : ((Number) row[3]).intValue();
            long jobQueued = ((Number) row[4]).longValue();
            long jobPending = row[5] == null ? 0L : ((Number) row[5]).longValue();
            LocalDateTime oldestDueAt = (LocalDateTime) row[6];
            boolean dueNow = oldestDueAt == null || !oldestDueAt.isAfter(now);
            boolean eligible = jobStatus == JobStatus.ACTIVE && dueNow;
            long age = oldestDueAt != null && dueNow
                    ? Math.max(0, Duration.between(oldestDueAt, now).getSeconds()) : 0L;
            jobs.add(QueueJobSummary.builder()
                    .jobId(jobId)
                    .jobName(jobName)
                    .jobStatus(jobStatus)
                    .priority(priority)
                    .queuedRuns(jobQueued)
                    .pendingRuns(jobPending)
                    .retryingRuns(Math.max(0, jobQueued - jobPending))
                    .oldestDueAt(oldestDueAt)
                    .oldestDueAgeSeconds(age)
                    .eligible(eligible)
                    .build());
        }

        return QueueSummaryResponse.builder()
                .generatedAt(now)
                .queuedRuns(queued)
                .pendingRuns(pending)
                .retryingRuns(Math.max(0, queued - pending))
                .dueRuns(due)
                .delayedRuns(delayed)
                .blockedRuns(blocked)
                .runningRuns(runRepository.countByStatus(RunStatus.RUNNING))
                .oldestDueAgeSeconds(oldestDueAge)
                .workersActive(workerRepository.countByStatus(WorkerStatus.ACTIVE))
                .workersInactive(workerRepository.countByStatus(WorkerStatus.INACTIVE))
                .workersDraining(workerRepository.countByStatus(WorkerStatus.DRAINING))
                .workersOffline(workerRepository.countByStatus(WorkerStatus.OFFLINE))
                .dispatchInFlight(dispatchPool.inFlightCount())
                .dispatchQueued(dispatchPool.queuedCount())
                .jobs(jobs)
                .build();
    }

    /**
     * Ordered queue listing. Defaults to QUEUED; RUNNING returns soonest lease
     * expiry first. Queue position is global across pages.
     */
    @Transactional(readOnly = true)
    public PaginatedResponse<JobRunResponse> list(RunStatus status, int page, int size) {
        if (page < 0) throw new IllegalArgumentException("page must be >= 0");
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be 1.." + MAX_PAGE_SIZE);
        }
        RunStatus filter = status == null ? RunStatus.QUEUED : status;
        if (filter != RunStatus.QUEUED && filter != RunStatus.RUNNING) {
            throw new IllegalArgumentException("status must be QUEUED or RUNNING");
        }
        PageRequest pageable = PageRequest.of(page, size);
        LocalDateTime now = LocalDateTime.now();
        Page<JobRun> result = filter == RunStatus.QUEUED
                ? runRepository.findQueuedForQueue(filter, now, JobStatus.ACTIVE, pageable)
                : runRepository.findRunningForQueue(filter, pageable);

        List<JobRunResponse> items = new ArrayList<>(result.getNumberOfElements());
        long offset = (long) page * size;
        int index = 0;
        for (JobRun run : result.getContent()) {
            JobRunResponse response = runOpsService.toResponse(run);
            response.setQueuePosition(offset + index + 1);
            if (run.getStatus() == RunStatus.QUEUED) {
                JobStatus jobStatus = run.getJob() != null ? run.getJob().getStatus() : null;
                LocalDateTime dueAt = run.getNextAttemptAt();
                boolean eligible = jobStatus == JobStatus.ACTIVE && (dueAt == null || !dueAt.isAfter(now));
                response.setEligible(eligible);
                if (!eligible) {
                    response.setBlockReason(jobStatus != JobStatus.ACTIVE ? "JOB_INACTIVE" : "DELAYED");
                }
            }
            items.add(response);
            index++;
        }
        return PaginatedResponse.<JobRunResponse>builder()
                .items(items).page(page).size(size)
                .totalElements(result.getTotalElements()).totalPages(result.getTotalPages())
                .build();
    }
}
