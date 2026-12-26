package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.FailureCategory;
import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.net.SocketTimeoutException;

import static org.junit.jupiter.api.Assertions.*;

class FailureClassifierTest {

    private final FailureClassifier classifier = new FailureClassifier();

    @Test
    void classifiesTransientFailuresAsRetryable() {
        FailureClassification c = classifier.classify("HTTP 503 Service Unavailable");
        assertEquals(FailureCategory.TRANSIENT, c.category());
        assertTrue(c.retryable());
        assertEquals("TRANSIENT", c.errorCode());
    }

    @Test
    void classifiesNonRetryableFailures() {
        FailureClassification validation = classifier.classify("Invalid payload: missing jobId");
        assertEquals(FailureCategory.VALIDATION_ERROR, validation.category());
        assertFalse(validation.retryable());

        FailureClassification permanent = classifier.classify("HTTP 404 Not Found");
        assertEquals(FailureCategory.PERMANENT, permanent.category());
        assertFalse(permanent.retryable());

        FailureClassification cancelled = classifier.classify("Job cancelled by operator");
        assertEquals(FailureCategory.CANCELLED, cancelled.category());
        assertFalse(cancelled.retryable());
    }

    @Test
    void classifiesExceptionsByTypeAndMessage() {
        FailureClassification timeout = classifier.classify(new SocketTimeoutException("read timed out"));
        assertEquals(FailureCategory.TIMEOUT, timeout.category());
        assertTrue(timeout.retryable());

        FailureClassification unreachable = classifier.classify(new ConnectException("Connection refused"));
        assertEquals(FailureCategory.WORKER_UNAVAILABLE, unreachable.category());
        assertTrue(unreachable.retryable());

        FailureClassification illegal = classifier.classify(new IllegalArgumentException("bad argument"));
        assertEquals(FailureCategory.VALIDATION_ERROR, illegal.category());
        assertFalse(illegal.retryable());
    }

    @Test
    void classifiesLeaseExpiryAndExecutionErrors() {
        FailureClassification lease = classifier.classify("Stale lease for run 7; lease expired");
        assertEquals(FailureCategory.LEASE_EXPIRED, lease.category());
        assertTrue(lease.retryable());

        FailureClassification execution = classifier.classify("execution failed: exit code 2");
        assertEquals(FailureCategory.EXECUTION_ERROR, execution.category());
        assertTrue(execution.retryable());

        FailureClassification config = classifier.classify("Unknown job type: report");
        assertEquals(FailureCategory.CONFIGURATION_ERROR, config.category());
        assertFalse(config.retryable());
    }

    @Test
    void unknownAndNullAreRetryableByDefault() {
        FailureClassification unknown = classifier.classify("something strange happened");
        assertEquals(FailureCategory.UNKNOWN, unknown.category());
        assertTrue(unknown.retryable());

        FailureClassification empty = classifier.classify((String) null);
        assertEquals(FailureCategory.UNKNOWN, empty.category());
        assertTrue(empty.retryable());
        assertEquals("Unknown failure", empty.sanitizedMessage());
    }

    @Test
    void sanitizeStripsAnsiStacksAndRedactsSecrets() {
        String raw = "\u001B[31mERROR\u001B[0m boom\n"
                + "\tat com.acme.Foo.bar(Foo.java:10)\n"
                + "Caused by: java.lang.RuntimeException: nested\n"
                + "password=hunter2 token: abc123 Authorization: Bearer xyz.abc "
                + "http://user:pass@host.example/path {\"apiKey\":\"jsonkey\"}";

        String clean = classifier.sanitizeError(raw);

        assertNotNull(clean);
        assertFalse(clean.contains("\u001B[31m"));
        assertFalse(clean.contains("com.acme.Foo.bar"));
        assertFalse(clean.contains("Caused by"));
        assertFalse(clean.contains("hunter2"));
        assertFalse(clean.contains("abc123"));
        assertFalse(clean.contains("xyz.abc"));
        assertFalse(clean.contains("pass@"));
        assertFalse(clean.contains("jsonkey"));
        assertTrue(clean.contains("[REDACTED]"));
        assertTrue(clean.startsWith("ERROR boom"));
    }

    @Test
    void sanitizeTruncatesToConfiguredBound() {
        FailureClassifier bounded = new FailureClassifier(
                FailureClassifier.DEFAULT_RETRYABLE_CATEGORIES, 20);
        String clean = bounded.sanitizeError("abcdefghijklmnopqrstuvwxyz0123456789");
        assertNotNull(clean);
        assertEquals(20, clean.length());
        assertTrue(clean.endsWith("..."));
        
        assertNull(bounded.sanitizeError(null));
        assertNull(bounded.sanitizeError("  \n\tat com.acme.Foo.bar(Foo.java:1)"));
    }

    @Test
    void configurableRetryableCategoriesAreValidated() {
        FailureClassifier configurable = new FailureClassifier("TIMEOUT", 512);
        assertTrue(configurable.isRetryable(FailureCategory.TIMEOUT));
        assertFalse(configurable.isRetryable(FailureCategory.UNKNOWN));
        assertEquals(FailureCategory.UNKNOWN, configurable.classify("boom").category());
        assertFalse(configurable.classify("boom").retryable());

        assertThrows(IllegalArgumentException.class, () -> new FailureClassifier("TIMEOUT,NOT_REAL", 512));
    }
}
