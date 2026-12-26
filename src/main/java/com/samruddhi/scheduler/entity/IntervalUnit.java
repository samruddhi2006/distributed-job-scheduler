package com.samruddhi.scheduler.entity;

/**
 * Unit for a fixed-rate recurring interval schedule.
 */
public enum IntervalUnit {
    SECONDS(1L),
    MINUTES(60L),
    HOURS(3600L),
    DAYS(86400L);

    private final long seconds;

    IntervalUnit(long seconds) {
        this.seconds = seconds;
    }

    public long toSeconds() {
        return seconds;
    }
}
