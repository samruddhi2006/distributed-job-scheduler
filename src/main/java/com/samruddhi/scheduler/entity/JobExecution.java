package com.samruddhi.scheduler.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "job_execution")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class JobExecution {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "job_id", nullable = false)
    private Job job;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "worker_id")
    private Worker worker;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ExecutionStatus status;

    private LocalDateTime startTime;

    private LocalDateTime endTime;

    /**
     * Current attempt number.
     *
     * First execution = 1
     * First retry    = 2
     * Second retry   = 3
     */
    @Column(nullable = false)
    private Integer attemptNumber;

    @Column(columnDefinition = "TEXT")
    private String errorMessage;

    private LocalDateTime createdAt;

    /**
     * Number of retries already performed.
     *
     * Initial execution = 0
     * First retry       = 1
     * Second retry      = 2
     */
    @Column(nullable = false)
    @Builder.Default
    private Integer retryCount = 0;

    @PrePersist
    public void onCreate() {

        LocalDateTime now = LocalDateTime.now();

        if (createdAt == null) {
            createdAt = now;
        }

        if (startTime == null) {
            startTime = now;
        }

        if (attemptNumber == null) {
            attemptNumber = 1;
        }

        if (retryCount == null) {
            retryCount = 0;
        }
    }

    /**
     * Moves this execution to its next retry attempt.
     *
     * Example:
     *
     * attempt 1, retry 0
     *        ↓
     * attempt 2, retry 1
     */
    public void moveToNextAttempt() {

        if (retryCount == null) {
            retryCount = 0;
        }

        if (attemptNumber == null) {
            attemptNumber = 1;
        }

        retryCount++;
        attemptNumber++;
    }
}

