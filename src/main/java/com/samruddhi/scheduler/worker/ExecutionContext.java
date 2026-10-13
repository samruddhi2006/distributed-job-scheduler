package com.samruddhi.scheduler.worker;

/**
 * Per-attempt execution context threaded from scheduler to executor.
 * Null-tolerant: legacy dispatches carry {@link #empty()}.
 */
public record ExecutionContext(Long runId, Integer attemptNumber, String idempotencyKey, String traceId) {

    public static ExecutionContext empty() {
        return new ExecutionContext(null, null, null, null);
    }

    public boolean hasRun() {
        return runId != null;
    }
}
