package com.samruddhi.scheduler.entity;

/**
 * Authorization roles. ADMIN manages everything (jobs, workers, users, audit);
 * OPERATOR may read all operational data and act on runs (trigger/retry/
 * rerun/cancel) but cannot change schedules, administer workers or users, or
 * read the audit trail.
 */
public enum AppRole {
    ADMIN,
    OPERATOR
}
