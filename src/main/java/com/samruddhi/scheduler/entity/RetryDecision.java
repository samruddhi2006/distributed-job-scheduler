package com.samruddhi.scheduler.entity;

/**
 * What the scheduler decided to do after a failed attempt.
 */
public enum RetryDecision {
    /** A retry was scheduled with a persisted backoff delay. */
    RETRY,
    /** The failure was classified non-retryable; the run was dead-lettered. */
    NO_RETRY,
    /** The retry budget was exhausted; the run became EXHAUSTED. */
    EXHAUSTED,
    /** Cancellation won over the failure; the run converged to CANCELLED. */
    CANCELLED
}
