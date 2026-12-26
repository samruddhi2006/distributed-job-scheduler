package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.PublicStatus;
import com.samruddhi.scheduler.entity.RunStatus;

import java.util.List;

/**
 * Single translation point from internal persistence enums to the normalized
 * public vocabulary. Keeping this in one class guarantees every endpoint maps
 * the same internal state to the same public state.
 */
public final class StatusMapper {

    private StatusMapper() {
    }

    /**
     * Maps a run's internal status. A QUEUED run that has already made at least
     * one attempt is "retrying"; a never-attempted QUEUED run is "pending".
     */
    public static PublicStatus toPublic(RunStatus status, Integer attemptCount) {
        if (status == null) {
            return null;
        }
        return switch (status) {
            case QUEUED -> (attemptCount != null && attemptCount > 0)
                    ? PublicStatus.RETRYING : PublicStatus.PENDING;
            case RUNNING -> PublicStatus.RUNNING;
            case SUCCEEDED -> PublicStatus.COMPLETED;
            case FAILED, EXHAUSTED -> PublicStatus.FAILED;
            case CANCELLED -> PublicStatus.CANCELLED;
        };
    }

    /**
     * Maps a job's lifecycle status. ACTIVE/PAUSED both mean "not terminal yet"
     * and map to PENDING; execution outcomes live on the job's runs.
     */
    public static PublicStatus toPublic(JobStatus status) {
        if (status == null) {
            return null;
        }
        return switch (status) {
            case ACTIVE, PAUSED -> PublicStatus.PENDING;
            case COMPLETED -> PublicStatus.COMPLETED;
            case FAILED -> PublicStatus.FAILED;
        };
    }

    /** Internal job statuses that a job-level public-status filter selects. */
    public static List<JobStatus> jobStatusesFor(PublicStatus status) {
        if (status == null) {
            return List.of();
        }
        return switch (status) {
            case PENDING -> List.of(JobStatus.ACTIVE, JobStatus.PAUSED);
            case COMPLETED -> List.of(JobStatus.COMPLETED);
            case FAILED -> List.of(JobStatus.FAILED);
            // Job rows have no execution-level state; these filters apply to runs.
            case RUNNING, RETRYING, CANCELLED -> List.of();
        };
    }
}
