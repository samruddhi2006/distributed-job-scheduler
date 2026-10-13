package com.samruddhi.scheduler.exception;

public class WorkerCommunicationException extends RuntimeException {
    public WorkerCommunicationException(String message) {
        super(message);
    }

    public WorkerCommunicationException(String message, Throwable cause) {
        super(message, cause);
    }
}
