package com.samruddhi.scheduler.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "workers")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Worker {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;


    @Column(nullable = false, unique = true)
    private String workerName;


    @Column(nullable = false)
    private String host;

    private Integer port;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private WorkerStatus status;

    /** Administrative intent: false means the worker must not receive leases. */
    @Column(nullable = false)
    @Builder.Default
    private boolean enabled = true;

    /** Administrative acceptance intent: true while gracefully draining. */
    @Column(nullable = false)
    @Builder.Default
    private boolean draining = false;

    /** Observed liveness, separate from administrative enabled/draining intent. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    @Builder.Default
    private WorkerLiveness liveness = WorkerLiveness.UNKNOWN;

    private LocalDateTime lastHeartbeat;

    /** Comma-separated executor types this worker can run; NULL/blank = all. */
    private String capabilities;

    /** Advertised worker software version (informational). */
    @Column(name = "software_version")
    private String softwareVersion;

    /** Max concurrent RUNNING runs; NULL = unlimited. */
    @Column(name = "max_concurrency")
    private Integer maxConcurrency;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /**
     * Recompute the legacy availability status from separated administrative
     * intent and observed liveness. Never call this to infer liveness.
     */
    public void refreshStatus() {
        if (!enabled) {
            status = WorkerStatus.OFFLINE;
        } else if (draining) {
            status = WorkerStatus.DRAINING;
        } else if (liveness == WorkerLiveness.ONLINE) {
            status = WorkerStatus.ACTIVE;
        } else {
            status = WorkerStatus.INACTIVE;
        }
    }

    @PrePersist
    public void onCreate(){

        LocalDateTime now = LocalDateTime.now();

        createdAt = now;
        updatedAt = now;
        lastHeartbeat = now;

        if(status == null){
            status = WorkerStatus.ACTIVE;
        }
    }

    @PreUpdate
    public void onUpdate(){

        updatedAt = LocalDateTime.now();
    }
}
