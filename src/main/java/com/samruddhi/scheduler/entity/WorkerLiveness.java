package com.samruddhi.scheduler.entity;

/**
 * Persisted worker liveness, separate from administrative intent:
 * ONLINE (fresh heartbeat), STALE (timeout exceeded), OFFLINE (offline timeout
 * exceeded), UNKNOWN (no heartbeat recorded yet).
 */
public enum WorkerLiveness {
    ONLINE,
    STALE,
    OFFLINE,
    UNKNOWN
}
