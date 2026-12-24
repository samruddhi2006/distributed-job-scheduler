package com.samruddhi.scheduler.exception;

/**
 * A request that conflicts with current resource state (stale version,
 * ineligible transition attempted as a conflict). Always maps to HTTP 409.
 */
public class ConflictException extends RuntimeException {
    public ConflictException(String message) {
        super(message);
    }
}
