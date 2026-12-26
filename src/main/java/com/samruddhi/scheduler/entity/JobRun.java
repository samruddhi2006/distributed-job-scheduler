package com.samruddhi.scheduler.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "job_run",
        uniqueConstraints = @UniqueConstraint(columnNames = {"job_id", "occurrence_key"}),
        indexes = {
                @Index(name = "idx_run_status_next", columnList = "status,next_attempt_at"),
                @Index(name = "idx_run_job", columnList = "job_id")
        })
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class JobRun {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "job_id", nullable = false)
    private Job job;

    /** Stable identity per logical occurrence (I1). Cron slot or manual UUID. */
    @Column(name = "occurrence_key", nullable = false)
    private String occurrenceKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RunStatus status;

    /** Attempts made so far (initial + retries). */
    @Column(name = "attempt_count", nullable = false)
    @Builder.Default
    private Integer attemptCount = 0;

    @Column(name = "max_attempts", nullable = false)
    private Integer maxAttempts;

    /** When the next attempt becomes eligible (persisted, crash-safe). */
    @Column(name = "next_attempt_at")
    private LocalDateTime nextAttemptAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "owner_worker_id")
    private Worker ownerWorker;

    /** Current valid owner token (I2). Null when unclaimed. */
    @Column(name = "lease_token")
    private UUID leaseToken;

    /** Fencing generation, bumped on every claim (I2). */
    @Column(nullable = false)
    @Builder.Default
    private Long fencing = 0L;

    @Column(name = "lease_expires_at")
    private LocalDateTime leaseExpiresAt;

    /** Client-supplied idempotency key for manual triggers (nullable). */
    @Column(name = "idempotency_key")
    private String idempotencyKey;

    /**
     * Cooperative cancellation for RUNNING runs. Set by cancel API; the worker
     * pre-check and reconciler honor it. Never claims to stop an external side
     * effect — see cancel semantics in RunController.
     */
    @Column(name = "cancel_requested")
    @Builder.Default
    private Boolean cancelRequested = false;

    /** Per-run payload override for manual triggers (null = use job payload). */
    @Column(name = "run_payload", columnDefinition = "TEXT")
    private String runPayload;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "exhausted_at")
    private LocalDateTime exhaustedAt;

    /** Final failure category for a dead-lettered terminal run. */
    @Enumerated(EnumType.STRING)
    @Column(name = "failure_category", length = 32)
    private FailureCategory failureCategory;

    /** Non-null when the run is in the dead-letter state (FAILED/EXHAUSTED). */
    @Column(name = "dead_lettered_at")
    private LocalDateTime deadLetteredAt;

    @Column(name = "dead_letter_reason", columnDefinition = "TEXT")
    private String deadLetterReason;

    /** Wall‑clock span from first attempt start to last attempt end, ms; null when no attempts. */
    @Column(name = "duration_ms")
    private Long durationMs;

    /** First attempt start (UTC); null before the first attempt or when no attempts exist. */
    @Column(name = "started_at")
    private LocalDateTime startedAt;

    /** Last finished attempt end (UTC); null while no attempt has finished. */
    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @PrePersist
    public void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
        if (fencing == null) fencing = 0L;
        if (attemptCount == null) attemptCount = 0;
        if (status == null) status = RunStatus.QUEUED;
        // durationMs / startedAt / completedAt are left null until a back‑fill migration runs.
    }

    @PreUpdate
    public void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
