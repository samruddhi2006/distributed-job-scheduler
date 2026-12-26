package com.samruddhi.scheduler.entity;

/**
 * How a job's occurrences are produced.
 *
 * <ul>
 *   <li>{@link #CRON} — recurring schedule driven by {@code scheduleExpression}.</li>
 *   <li>{@link #INTERVAL} — fixed-rate recurring schedule driven by
 *       {@code intervalValue} + {@code intervalUnit}; the next slot is anchored
 *       on the previous scheduled slot (not on completion).</li>
 *   <li>{@link #ONCE} — a single durable run materialized at submission time and
 *       made eligible at {@code runAt} (immediate = now).</li>
 * </ul>
 */
public enum ScheduleType {
    CRON,
    INTERVAL,
    ONCE
}
