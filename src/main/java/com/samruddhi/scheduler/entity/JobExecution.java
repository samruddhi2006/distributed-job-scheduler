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

    @Column(nullable = false)
    private Integer attemptNumber;


    @Column(columnDefinition = "TEXT")
    private String errorMessage;


    private LocalDateTime createdAt;


    @Column(nullable = false)
    @Builder.Default
    private Integer retryCount = 0;


    @PrePersist
    public void onCreate() {

        createdAt = LocalDateTime.now();

        if (startTime == null) {
            startTime = LocalDateTime.now();
        }

        if (attemptNumber == null) {
            attemptNumber = 1;
        }
    }
}