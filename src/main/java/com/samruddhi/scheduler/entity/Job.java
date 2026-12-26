package com.samruddhi.scheduler.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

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

    /** CRON, INTERVAL or ONCE. ONCE jobs have no cron expression and a single run. */
    @Enumerated(EnumType.STRING)
    @Column(name = "schedule_type", nullable = false)
    @Builder.Default
    private ScheduleType scheduleType = ScheduleType.CRON;

    /** Cron expression for CRON jobs; NULL for INTERVAL/ONCE jobs. */
    private String scheduleExpression;

    /** Recurring interval magnitude for INTERVAL jobs; NULL otherwise. */
    @Column(name = "interval_value")
    private Integer intervalValue;

    /** Interval unit (SECONDS/MINUTES/HOURS/DAYS) for INTERVAL jobs; NULL otherwise. */
    @Enumerated(EnumType.STRING)
    @Column(name = "interval_unit", length = 16)
    private IntervalUnit intervalUnit;

    /** UTC instant a ONCE job becomes eligible; NULL for CRON/INTERVAL jobs. */
    @Column(name = "run_at")
    private LocalDateTime runAt;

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

    /** Per-job misfire policy (overrides global default). NULL = use global. */
    @Column(name = "misfire_policy", length = 16)
    private String misfirePolicy;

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
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    public void onUpdate(){
        updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

}
