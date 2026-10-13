package com.samruddhi.scheduler.worker;

import com.samruddhi.scheduler.entity.Job;

public interface JobExecutor {
    /**
     * Executes the job and returns truncated output.
     * @return executor output (already truncated to 64KB by implementations)
     */
    String execute(Job job);

    /**
     * Executes with run context (idempotency key, trace). Defaults to the
     * context-free path so existing executors keep working.
     */
    default String execute(Job job, ExecutionContext context) {
        return execute(job);
    }
}
