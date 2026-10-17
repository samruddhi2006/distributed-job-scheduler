package com.samruddhi.scheduler.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StartupSecretsCheckTest {

    @Test
    void flagsAllDefaults() {
        var issues = StartupSecretsCheck.findIssues("admin", "admin123", "change-me-worker-token", "admin");
        assertEquals(3, issues.size());
    }

    @Test
    void passesWithStrongSecrets() {
        var issues = StartupSecretsCheck.findIssues("ops", "s3cure-long-pass", "rotated-token-abc", "db-secret");
        assertTrue(issues.isEmpty());
    }

    @Test
    void blankWorkerTokenFlagged() {
        assertFalse(StartupSecretsCheck.findIssues("ops", "s3cure", "  ", "db-secret").isEmpty());
    }

    @Test
    void runnerFailsClosedWhenRequired() {
        var check = new StartupSecretsCheck("admin", "admin123", "change-me-worker-token", "admin", true);
        assertThrows(IllegalStateException.class, () -> check.run(null));
    }

    @Test
    void runnerWarnsOnlyByDefault() {
        var check = new StartupSecretsCheck("admin", "admin123", "change-me-worker-token", "admin", false);
        assertDoesNotThrow(() -> check.run(null));
    }
}
