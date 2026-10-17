package com.samruddhi.scheduler.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "jobs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder

public class Job {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    /** Matches V1 VARCHAR(1024); the JPA default (255) would diverge. */
    @Column(length = 1024)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private JobType type;

    @Column(nullable = false)
    private String scheduleExpression;

    @Column(nullable = false)
    @Builder.Default
    private Integer maxRetries = 3;

    @Column(nullable = false)
    @Builder.Default
    private Integer retryDelaySeconds = 60;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private JobStatus status;

    /** IANA zone; NULL rows (pre-V6) are treated as UTC everywhere. */
    @Builder.Default
    private String timezone = "UTC";

    @Column(name = "allow_overlap")
    @Builder.Default
    private Boolean allowOverlap = false;

    /** Opaque per-type payload (URL JSON / script / SQL). Size-limited at API layer. */
    @Column(columnDefinition = "TEXT")
    private String payload;

    @Column(name = "payload_version")
    @Builder.Default
    private Integer payloadVersion = 1;

    @Column(name = "timeout_seconds")
    @Builder.Default
    private Integer timeoutSeconds = 30;

    @Builder.Default
    private Integer priority = 5;

    /** Optimistic-lock revision for claim paths. */
    @Version
    private Long version;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    private LocalDateTime lastExecutedAt;

    /** UTC instant of the last scheduled slot materialized as a JobRun. */
    @Column(name = "last_slot_at")
    private LocalDateTime lastSlotAt;

    /** UTC instant of the next known fire time (informational; UNIQUE run key is authoritative). */
    @Column(name = "next_run_at")
    private LocalDateTime nextRunAt;

    /** Bumped on cron/timezone edits so obsolete queued runs can be detected. */
    @Column(name = "schedule_generation")
    @Builder.Default
    private Long scheduleGeneration = 0L;

    @PrePersist
    public void onCreate(){
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    public void onUpdate(){
        updatedAt = LocalDateTime.now();
    }

}
