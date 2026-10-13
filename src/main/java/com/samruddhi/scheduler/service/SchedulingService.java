package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.metrics.SchedulerMetrics;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.scheduler.OccurrenceKeyGenerator;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PessimisticLockException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

/**
 * Cron-to-run materialization with a concurrency-safe cursor (correction 3).
 *
 * <p>Each job advances {@code last_slot_at}/{@code next_run_at} under a
 * PESSIMISTIC_WRITE row lock in the same transaction that creates the run.
 * {@code UNIQUE(job_id, occurrence_key)} remains the backstop: a scheduler
 * that loses the lock race either blocks-then-sees-fresh-state or catches an
 * optimistic/pessimistic conflict and skips — never a duplicate run.
 *
 * <p>Misfire policy (latest-only): missed slots collapse to the latest due
 * slot; the skipped count is logged, not materialized.
 */
@Service
public class SchedulingService {

    private static final Logger log = LoggerFactory.getLogger(SchedulingService.class);

    private final JobRepository jobRepository;
    private final JobRunRepository runRepository;
    private final JobRunService jobRunService;
    private final OccurrenceKeyGenerator keys;
    private final SchedulerMetrics metrics;
    private final int maxCatchupIterations;
    private final String misfirePolicy;

    public SchedulingService(JobRepository jobRepository, JobRunRepository runRepository,
                             JobRunService jobRunService, OccurrenceKeyGenerator keys,
                             SchedulerMetrics metrics,
                             @Value("${scheduler.max-catchup-slots:500}") int maxCatchupIterations,
                             @Value("${scheduler.misfire-policy:LATEST_ONLY}") String misfirePolicy) {
        this.jobRepository = jobRepository;
        this.runRepository = runRepository;
        this.jobRunService = jobRunService;
        this.keys = keys;
        this.metrics = metrics;
        this.maxCatchupIterations = Math.max(1, maxCatchupIterations);
        this.misfirePolicy = misfirePolicy == null ? "LATEST_ONLY" : misfirePolicy.strip().toUpperCase();
        if (!"LATEST_ONLY".equals(this.misfirePolicy)) {
            throw new IllegalArgumentException(
                    "Unsupported scheduler.misfire-policy '" + misfirePolicy + "' (supported: LATEST_ONLY)");
        }
    }

    /**
     * Materializes at most one due run for the job. Returns the run when a due
     * slot was materialized, empty when nothing is due, the job is inactive,
     * overlap policy defers creation, or this scheduler lost a cursor race.
     */
    @Transactional
    public Optional<JobRun> ensureDueRun(Long jobId) {
        Job job;
        try {
            job = jobRepository.findByIdForUpdate(jobId).orElse(null);
        } catch (PessimisticLockException | PessimisticLockingFailureException e) {
            log.debug("Cursor lock busy for job {}, skipping tick", jobId);
            return Optional.empty();
        }
        if (job == null || job.getStatus() != JobStatus.ACTIVE) return Optional.empty();

        ZoneId zone = keys.zoneOf(job.getTimezone());
        Instant now = Instant.now();
        Instant cursor = toInstant(job.getLastSlotAt() != null ? job.getLastSlotAt()
                : job.getCreatedAt() != null ? job.getCreatedAt() : LocalDateTime.now());

        var slot = keys.nextSlot(job.getScheduleExpression(), zone, cursor).orElse(null);
        if (slot == null) return Optional.empty();
        if (slot.slot().toInstant().isAfter(now)) {
            // Nothing due: publish the upcoming fire time for efficient selection.
            job.setNextRunAt(fromInstant(slot.slot().toInstant()));
            jobRepository.save(job);
            return Optional.empty();
        }

        // Misfire catch-up: collapse to the latest due slot (bounded).
        int skipped = 0;
        var latest = slot;
        while (skipped < maxCatchupIterations) {
            var following = keys.nextSlot(job.getScheduleExpression(), zone, latest.slot().toInstant()).orElse(null);
            if (following == null || following.slot().toInstant().isAfter(now)) break;
            latest = following;
            skipped++;
        }
        if (skipped > 0) {
            log.info("Job {} misfire: collapsed {} missed slots to {}", job.getName(), skipped, latest.occurrenceKey());
            metrics.misfireSlotsSkipped(skipped);
        }

        // Overlap policy: while a run is still active, defer (cursor stays so the
        // occurrence is reconsidered next tick rather than dropped silently — but
        // to bound QUEUED growth, skip creating when a QUEUED run already waits).
        boolean activeExists = runRepository.existsByJobIdAndStatusIn(
                job.getId(), List.of(RunStatus.QUEUED, RunStatus.RUNNING));
        if (Boolean.FALSE.equals(job.getAllowOverlap()) && activeExists) {
            log.debug("Job {} deferred (overlap=false, active run present)", job.getName());
            return Optional.empty();
        }

        int maxAttempts = (job.getMaxRetries() == null ? 0 : Math.max(0, job.getMaxRetries())) + 1;
        JobRun run;
        try {
            boolean preexisting = runRepository.findByJobIdAndOccurrenceKey(
                    job.getId(), latest.occurrenceKey()).isPresent();
            run = jobRunService.getOrCreateRun(job, latest.occurrenceKey(), maxAttempts);
            if (!preexisting) metrics.runCreated();
        } catch (OptimisticLockException | PessimisticLockException | PessimisticLockingFailureException
                | DataIntegrityViolationException e) {
            // Lost a creation race (or lock race): the winner's row is found
            // via pre-check on the next tick. Skipping is always safe here.
            log.debug("Run creation raced for job {}, skipping", jobId);
            return Optional.empty();
        }
        job.setLastSlotAt(fromInstant(latest.slot().toInstant()));
        var following = keys.nextSlot(job.getScheduleExpression(), zone, latest.slot().toInstant()).orElse(null);
        job.setNextRunAt(following == null ? null : fromInstant(following.slot().toInstant()));
        jobRepository.save(job);
        return Optional.of(run);
    }

    private static Instant toInstant(LocalDateTime ldt) {
        return ldt.atZone(ZoneOffset.UTC).toInstant();
    }

    private static LocalDateTime fromInstant(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
