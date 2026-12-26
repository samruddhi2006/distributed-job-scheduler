package com.samruddhi.scheduler.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "job_attempt",
        uniqueConstraints = @UniqueConstraint(columnNames = {"run_id", "attempt_number"}),
        indexes = @Index(name = "idx_attempt_run", columnList = "run_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class JobAttempt {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "run_id", nullable = false)
    private JobRun run;

    @Column(name = "attempt_number", nullable = false)
    private Integer attemptNumber;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "worker_id")
    private Worker worker;

    @Column(name = "lease_token", nullable = false)
    private UUID leaseToken;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AttemptStatus status;

    /** Truncated executor output (max 64KB enforced in service). */
    @Column(columnDefinition = "TEXT")
    private String output;

    @Column(columnDefinition = "TEXT")
    private String error;

    @Enumerated(EnumType.STRING)
    @Column(name = "failure_category", length = 32)
    private FailureCategory failureCategory;

    @Enumerated(EnumType.STRING)
    @Column(name = "retry_decision", length = 32)
    private RetryDecision retryDecision;

    @Column(name = "retry_delay_seconds")
    private Long retryDelaySeconds;

    @Column(name = "next_retry_at")
    private LocalDateTime nextRetryAt;

    @Column(name = "lease_expired", nullable = false)
    @Builder.Default
    private Boolean leaseExpired = false;

    @Column(name = "error_code", length = 64)
    private String errorCode;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "ended_at")
    private LocalDateTime endedAt;

    @PrePersist
    public void onCreate() {
        if (startedAt == null) startedAt = LocalDateTime.now();
        if (status == null) status = AttemptStatus.CLAIMED;
    }
}
