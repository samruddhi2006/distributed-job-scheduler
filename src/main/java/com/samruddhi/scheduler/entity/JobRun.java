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

    @PrePersist
    public void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
        if (attemptCount == null) attemptCount = 0;
        if (fencing == null) fencing = 0L;
        if (status == null) status = RunStatus.QUEUED;
    }

    @PreUpdate
    public void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
