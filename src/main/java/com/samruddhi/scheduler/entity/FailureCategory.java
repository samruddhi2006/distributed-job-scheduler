package com.samruddhi.scheduler.entity;

/**
 * Deterministic classification of a failed attempt. The category drives
 * retryability, bounded failure metrics and operator-facing diagnostics.
 */
public enum FailureCategory {
    /** Transient downstream/network problem (5xx, reset, temporary unavailability). */
    TRANSIENT,
    /** Failure that will not succeed without changing the job or its input. */
    PERMANENT,
    /** Execution or dispatch timed out. */
    TIMEOUT,
    /** No healthy/capable worker was available or the worker was unreachable. */
    WORKER_UNAVAILABLE,
    /** The worker lease expired or was superseded before an ack. */
    LEASE_EXPIRED,
    /** The worker ran the job and reported a failure. */
    EXECUTION_ERROR,
    /** Missing/invalid executor or job configuration. */
    CONFIGURATION_ERROR,
    /** Malformed or rejected input/payload (4xx-style validation failure). */
    VALIDATION_ERROR,
    /** Cancellation won before completion. */
    CANCELLED,
    /** Anything the classifier could not identify deterministically. */
    UNKNOWN
}
