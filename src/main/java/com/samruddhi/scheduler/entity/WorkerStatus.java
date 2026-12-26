package com.samruddhi.scheduler.entity;

public enum WorkerStatus {

    ACTIVE,

    INACTIVE,

    OFFLINE,

    /** Still heartbeating but not selected for new leases; draining in-flight work. */
    DRAINING
}