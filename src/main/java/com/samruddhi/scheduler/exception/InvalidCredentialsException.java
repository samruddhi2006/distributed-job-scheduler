package com.samruddhi.scheduler.exception;

/** Wrong username/password (or wrong current password). Mapped to 401. */
public class InvalidCredentialsException extends RuntimeException {

    public InvalidCredentialsException(String message) {
        super(message);
    }
}
