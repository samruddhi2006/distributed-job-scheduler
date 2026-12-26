package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.ScheduleType;
import com.samruddhi.scheduler.metrics.SchedulerMetrics;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.scheduler.OccurrenceKeyGenerator;
import com.samruddhi.scheduler.scheduler.ScheduleValidator;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PessimisticLockException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.samruddhi.scheduler.service.AuditService;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Schedule-to-run materialization with a concurrency-safe cursor (correction 3).
 *
 * <p>Supports recurring CRON and fixed-rate INTERVAL schedules. Each job
 * advances {@code last_slot_at}/{@code next_run_at} under a PESSIMISTIC_WRITE
 * row lock in the same transaction that creates the run.
 * {@code UNIQUE(job_id, occurrence_key)} remains the backstop: a scheduler that
 * loses the lock race either blocks-then-sees-fresh-state or catches an
 * optimistic/pessimistic conflict and skips — never a duplicate run.
 *
 * <p>Misfire policy:
 * <ul>
 *   <li>Per-job {@code misfire_policy} column takes precedence.</li>
 *   <li>Global {@code scheduler.misfire-policy} default: {@code LATEST_ONLY}.</li>
 *   <li>{@code SKIP} — when a fire time is missed (older than
 *       {@code scheduler.misfire-threshold-seconds}), do not run it; advance the
 *       cursor past it and wait for the next future slot.</li>
 *   <li>{@code LATEST_ONLY} (alias {@code RUN_ONCE}) — missed slots collapse to
 *       the latest due slot; earlier slots are counted as skipped, never
 *       materialized.</li>
 *   <li>{@code CATCH_UP} — materialize every missed slot, bounded by
 *       {@code scheduler.max-catchup-slots} per tick and by
 *       {@code scheduler.max-missed-age-seconds}.</li>
 * </ul>
 *
 * <p>Backlog recovery: slots older than {@code max-missed-age-seconds} are
 * never materialized (skipped and counted); if even the latest due slot is
 * stale, or a collapsing policy hits the per-tick slot cap, the cursor jumps to
 * now so a long outage cannot wedge or flood the queue.
 *
 * <p>A slot is only treated as a <em>misfire</em> when it is older than the
 * threshold (default 60s). Keeping the threshold separate from the poll cadence
 * lets operators distinguish a slightly late tick (normal, still runs) from a
 * true misfire (e.g. scheduler outage). A naive 0s threshold would classify
 * every normal tick as a misfire, making SKIP drop essentially every slot.
 * {@code LATEST_ONLY} is unaffected by the threshold (it always runs the latest).
 */
@Service
public class SchedulingService {

    private static final Logger log = LoggerFactory.getLogger(SchedulingService.class);
    static final long DEFAULT_MAX_MISSED_AGE_SECONDS = 86_400L;

    private final JobRepository jobRepository;
    private final JobRunRepository runRepository;
    private final JobRunService jobRunService;
    private final OccurrenceKeyGenerator keys;
    private final SchedulerMetrics metrics;
    private final AuditService audit;
    private final int maxCatchupIterations;
    private final String globalMisfirePolicy;
    private final long misfireThresholdSeconds;
    private final long maxMissedAgeSeconds;

    @Autowired
    public SchedulingService(JobRepository jobRepository, JobRunRepository runRepository,
                             JobRunService jobRunService, OccurrenceKeyGenerator keys,
                             SchedulerMetrics metrics, AuditService audit,
                             @Value("${scheduler.max-catchup-slots:500}") int maxCatchupIterations,
                             @Value("${scheduler.misfire-policy:LATEST_ONLY}") String globalMisfirePolicy,
                             @Value("${scheduler.misfire-threshold-seconds:60}") long misfireThresholdSeconds,
                             @Value("${scheduler.max-missed-age-seconds:86400}") long maxMissedAgeSeconds) {
        this.jobRepository = jobRepository;
        this.runRepository = runRepository;
        this.jobRunService = jobRunService;
        this.keys = keys;
        this.metrics = metrics;
        this.audit = audit;
        this.maxCatchupIterations = Math.max(1, maxCatchupIterations);
        String normalized = ScheduleValidator.normalizeMisfirePolicy(
                globalMisfirePolicy == null ? ScheduleValidator.LATEST_ONLY : globalMisfirePolicy);
        this.globalMisfirePolicy = normalized == null ? ScheduleValidator.LATEST_ONLY : normalized;
        this.misfireThresholdSeconds = Math.max(0, misfireThresholdSeconds);
        this.maxMissedAgeSeconds = Math.max(0, maxMissedAgeSeconds);
    }

    public SchedulingService(JobRepository jobRepository, JobRunRepository runRepository,
                             JobRunService jobRunService, OccurrenceKeyGenerator keys,
                             SchedulerMetrics metrics,
                             int maxCatchupIterations,
                             String globalMisfirePolicy,
                             long misfireThresholdSeconds,
                             long maxMissedAgeSeconds) {
        this.jobRepository = jobRepository;
        this.runRepository = runRepository;
        this.jobRunService = jobRunService;
        this.keys = keys;
        this.metrics = metrics;
        this.audit = null;
        this.maxCatchupIterations = Math.max(1, maxCatchupIterations);
        String normalized = ScheduleValidator.normalizeMisfirePolicy(
                globalMisfirePolicy == null ? ScheduleValidator.LATEST_ONLY : globalMisfirePolicy);
        this.globalMisfirePolicy = normalized == null ? ScheduleValidator.LATEST_ONLY : normalized;
        this.misfireThresholdSeconds = Math.max(0, misfireThresholdSeconds);
        this.maxMissedAgeSeconds = Math.max(0, maxMissedAgeSeconds);
    }

    public SchedulingService(JobRepository jobRepository, JobRunRepository runRepository,
                             JobRunService jobRunService, OccurrenceKeyGenerator keys,
                             SchedulerMetrics metrics,
                             int maxCatchupIterations,
                             String globalMisfirePolicy,
                             long maxMissedAgeSeconds) {
        this(jobRepository, runRepository, jobRunService, keys, metrics, maxCatchupIterations,
                globalMisfirePolicy, 60, maxMissedAgeSeconds);
    }

    private String effectiveMisfirePolicy(Job job) {
        try {
            String normalized = ScheduleValidator.normalizeMisfirePolicy(job.getMisfirePolicy());
            return normalized != null ? normalized : globalMisfirePolicy;
        } catch (IllegalArgumentException e) {
            log.warn("Job {} has unsupported misfirePolicy '{}'; using global {}",
                    job.getName(), job.getMisfirePolicy(), globalMisfirePolicy);
            return globalMisfirePolicy;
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
        // ONCE jobs have no recurring schedule; their single run is materialized
        // at creation time, so the recurring materializer must never touch them.
        ScheduleType type = job.getScheduleType();
        if (type == null || type == ScheduleType.ONCE) {
            return Optional.empty();
        }

        ZoneId zone = keys.zoneOf(job.getTimezone());
        Instant now = Instant.now();
        LocalDateTime cursorLdt = job.getLastSlotAt() != null ? job.getLastSlotAt()
                : job.getCreatedAt() != null ? job.getCreatedAt() : fromInstant(now);
        Instant cursor = toInstant(cursorLdt);

        var first = keys.nextSlotFor(job, zone, cursor).orElse(null);
        if (first == null) return Optional.empty();
        if (first.slot().toInstant().isAfter(now)) {
            // Nothing due: publish the upcoming fire time for efficient selection.
            job.setNextRunAt(fromInstant(first.slot().toInstant()));
            jobRepository.save(job);
            return Optional.empty();
        }

        // Collect every due slot (bounded) so the misfire policy can decide
        // between collapsing, running all, or skipping them.
        List<OccurrenceKeyGenerator.Slot> dueSlots = new ArrayList<>();
        var probe = first;
        int guard = 0;
        boolean truncated = false;
        while (guard <= maxCatchupIterations) {
            dueSlots.add(probe);
            var following = keys.nextSlotFor(job, zone, probe.slot().toInstant()).orElse(null);
            if (following == null || following.slot().toInstant().isAfter(now)) break;
            if (guard == maxCatchupIterations) {
                truncated = true;
                break;
            }
            probe = following;
            guard++;
        }
        var latest = dueSlots.get(dueSlots.size() - 1);
        String policy = effectiveMisfirePolicy(job);
        Instant cutoff = maxMissedAgeSeconds > 0 ? now.minusSeconds(maxMissedAgeSeconds) : null;

        // Backlog age bound: very old slots must not execute. If the entire
        // backlog is stale, skip it and restart the cursor from now.
        if (cutoff != null && latest.slot().toInstant().isBefore(cutoff)) {
            int skipped = dueSlots.size();
            log.info("Job {} backlog too old (latest {} < cutoff {}): skipped {} slots, cursor reset to now",
                    job.getName(), latest.slot().toInstant(), cutoff, skipped);
            metrics.misfireSlotsSkipped(skipped);
            resetCursor(job, zone, now);
            return Optional.empty();
        }

        // Collapsing policies need the true latest slot; when the per-tick cap
        // truncated scanning, skip the partial backlog and restart from now.
        if (truncated && !"CATCH_UP".equals(policy)) {
            int skipped = dueSlots.size();
            log.info("Job {} backlog exceeded {} slots under {}: skipped {} and cursor reset to now",
                    job.getName(), maxCatchupIterations, policy, skipped);
            metrics.misfireSlotsSkipped(skipped);
            resetCursor(job, zone, now);
            return Optional.empty();
        }

        boolean misfired = dueSlots.size() > 1
                || Duration.between(first.slot().toInstant(), now).getSeconds() > misfireThresholdSeconds;

        List<OccurrenceKeyGenerator.Slot> toMaterialize = switch (policy) {
            case "SKIP" -> misfired ? List.of() : List.of(first);
            case "CATCH_UP" -> cutoff == null ? dueSlots : dueSlots.stream()
                    .filter(s -> !s.slot().toInstant().isBefore(cutoff))
                    .toList();
            default -> List.of(latest); // LATEST_ONLY / RUN_ONCE
        };
        int skipped = dueSlots.size() - toMaterialize.size();
        if (skipped > 0) {
            log.info("Job {} misfire ({}, effective={}): skipped {} of {} due slots, latest {}",
                    job.getName(), job.getMisfirePolicy(), policy, skipped, dueSlots.size(), latest.occurrenceKey());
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
        List<JobRun> materialized = new ArrayList<>();
        for (OccurrenceKeyGenerator.Slot due : toMaterialize) {
            try {
                boolean preexisting = runRepository.findByJobIdAndOccurrenceKey(
                        job.getId(), due.occurrenceKey()).isPresent();
                JobRun run = jobRunService.getOrCreateRun(job, due.occurrenceKey(), maxAttempts);
                if (!preexisting) metrics.runCreated();
                materialized.add(run);
            } catch (OptimisticLockException | PessimisticLockException | PessimisticLockingFailureException
                    | DataIntegrityViolationException e) {
                // Lost a creation race (or lock race): the winner's row is found
                // via the pre-check on the next tick. Stop here; the cursor is
                // still advanced below so the tick makes progress.
                log.debug("Run creation raced for job {} (slot {}), stopping catch-up", jobId, due.occurrenceKey());
                break;
            }
        }

        // The cursor always advances to the latest due slot, even when the
        // policy materialized nothing (SKIP), so the same slots are never
        // reconsidered and the job cannot wedge on a missed window.
        advanceCursor(job, zone, latest.slot().toInstant());
        jobRepository.save(job);
        if (audit != null) {
            String actor = "system";
            int materializedCount = materialized.size();
            audit.audit(actor, "run.due_materialized", "job", job.getId(),
                    "runs=" + materializedCount + " job_status=" + job.getStatus());
        }
        return materialized.isEmpty() ? Optional.empty()
                : Optional.of(materialized.get(materialized.size() - 1));
    }

    private void advanceCursor(Job job, ZoneId zone, Instant cursorInstant) {
        job.setLastSlotAt(fromInstant(cursorInstant));
        var following = keys.nextSlotFor(job, zone, cursorInstant).orElse(null);
        job.setNextRunAt(following == null ? null : fromInstant(following.slot().toInstant()));
    }

    private void resetCursor(Job job, ZoneId zone, Instant now) {
        advanceCursor(job, zone, now);
        jobRepository.save(job);
    }

    private static Instant toInstant(LocalDateTime ldt) {
        return ldt.atZone(ZoneOffset.UTC).toInstant();
    }

    private static LocalDateTime fromInstant(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
