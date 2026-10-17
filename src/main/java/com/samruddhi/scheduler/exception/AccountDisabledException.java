package com.samruddhi.scheduler.exception;

/**
 * Login attempt against a disabled account. Mapped to 403 (not 401): the
 * credentials are not the problem, the account state is.
 */
public class AccountDisabledException extends RuntimeException {

    public AccountDisabledException(String message) {
        super(message);
    }
}
