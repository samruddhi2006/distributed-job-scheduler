package com.samruddhi.scheduler.exception;

public class WorkerExecutionException extends RuntimeException {
    public WorkerExecutionException(String message) {
        super(message);
    }

    public WorkerExecutionException(String message, Throwable cause) {
        super(message, cause);
    }
}
