package com.samruddhi.scheduler.entity;

public enum RunStatus {
    QUEUED,
    RUNNING,
    SUCCEEDED,
    FAILED,
    /** The run has exhausted its retry budget; no further attempts will be scheduled. */
    EXHAUSTED,
    CANCELLED
}
