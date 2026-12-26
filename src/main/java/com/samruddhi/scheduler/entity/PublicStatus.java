package com.samruddhi.scheduler.entity;

/**
 * Normalized status vocabulary exposed by the public API. Internal persistence
 * enums ({@link RunStatus}, {@link JobStatus}) remain unchanged; responses add
 * a mapped {@code publicStatus} so every endpoint speaks the same language.
 */
public enum PublicStatus {
    /** Waiting for execution (never attempted yet). */
    PENDING,
    /** Currently executing. */
    RUNNING,
    /** Successfully executed. */
    COMPLETED,
    /** Permanently failed (includes exhausted retries). */
    FAILED,
    /** Waiting for another execution attempt after a failure. */
    RETRYING,
    /** Cancelled. */
    CANCELLED
}
