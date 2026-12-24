package com.samruddhi.scheduler.config;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class LoginAttemptTrackerTest {

    private final Instant now = Instant.now();

    @Test
    void typosAreFree() {
        var tracker = new LoginAttemptTracker();
        for (int i = 0; i < 9; i++) tracker.recordFailure("1.2.3.4", now);
        var decision = tracker.evaluate("1.2.3.4", now);
        assertTrue(decision.allowed());
        assertEquals(0, decision.delayMs());
    }

    @Test
    void sustainedGuessingIsDelayedThenRejected() {
        var tracker = new LoginAttemptTracker();
        for (int i = 0; i < 15; i++) tracker.recordFailure("9.9.9.9", now);
        var delayed = tracker.evaluate("9.9.9.9", now);
        assertTrue(delayed.allowed());
        assertTrue(delayed.delayMs() > 0);
        for (int i = 0; i < 100; i++) tracker.recordFailure("9.9.9.9", now);
        assertFalse(tracker.evaluate("9.9.9.9", now).allowed());
    }

    @Test
    void windowDrainsAndSuccessResets() {
        var tracker = new LoginAttemptTracker();
        for (int i = 0; i < 50; i++) tracker.recordFailure("5.5.5.5", now);
        assertTrue(tracker.evaluate("5.5.5.5", now).delayMs() > 0);
        // Six minutes later the window is empty again.
        assertEquals(0, tracker.failureCount("5.5.5.5", now.plusSeconds(360)));
        assertTrue(tracker.evaluate("5.5.5.5", now.plusSeconds(360)).allowed());
        // A success clears the key immediately.
        for (int i = 0; i < 50; i++) tracker.recordFailure("6.6.6.6", now);
        tracker.recordSuccess("6.6.6.6");
        var decision = tracker.evaluate("6.6.6.6", now);
        assertTrue(decision.allowed());
        assertEquals(0, decision.delayMs());
    }

    @Test
    void loopbackIsNeverRejected() {
        var tracker = new LoginAttemptTracker();
        for (int i = 0; i < 500; i++) tracker.recordFailure("127.0.0.1", now);
        var decision = tracker.evaluate("127.0.0.1", now);
        assertTrue(decision.allowed());
        assertTrue(decision.delayMs() <= 1000);
    }

    @Test
    void keysAreIndependent() {
        var tracker = new LoginAttemptTracker();
        for (int i = 0; i < 200; i++) tracker.recordFailure("7.7.7.7", now);
        assertFalse(tracker.evaluate("7.7.7.7", now).allowed());
        var innocent = tracker.evaluate("8.8.8.8", now);
        assertTrue(innocent.allowed());
        assertEquals(0, innocent.delayMs());
    }
}
