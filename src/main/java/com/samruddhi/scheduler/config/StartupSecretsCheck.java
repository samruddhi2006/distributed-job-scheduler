package com.samruddhi.scheduler.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Production-secrets guard (Phase 5 §9.1). The project ships runnable
 * localhost defaults so development stays frictionless, but those defaults
 * must never reach production: admin credentials and the worker token are
 * bearer secrets sent on every request.
 *
 * <p>Behavior: always logs which defaults are still in use. When
 * {@code app.secrets.require-strong=true} (set it in production), startup
 * FAILS instead — fail-closed rather than serving an insecure instance.
 */
@Component
public class StartupSecretsCheck implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupSecretsCheck.class);

    static final String DEFAULT_ADMIN_USER = "admin";
    static final String DEFAULT_ADMIN_PASS = "admin123";
    static final String DEFAULT_WORKER_TOKEN = "change-me-worker-token";
    static final String DEFAULT_DB_PASS = "admin";

    private final String adminUser;
    private final String adminPass;
    private final String workerToken;
    private final String dbPass;
    private final boolean requireStrong;

    public StartupSecretsCheck(
            @Value("${spring.security.user.name:admin}") String adminUser,
            @Value("${spring.security.user.password:admin123}") String adminPass,
            @Value("${worker.auth-token:change-me-worker-token}") String workerToken,
            @Value("${spring.datasource.password:admin}") String dbPass,
            @Value("${app.secrets.require-strong:false}") boolean requireStrong) {
        this.adminUser = adminUser;
        this.adminPass = adminPass;
        this.workerToken = workerToken;
        this.dbPass = dbPass;
        this.requireStrong = requireStrong;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<String> issues = findIssues(adminUser, adminPass, workerToken, dbPass);
        if (issues.isEmpty()) {
            log.info("Secrets check passed (no default credentials in use)");
            return;
        }
        for (String issue : issues) {
            log.warn("SECRETS: {}", issue);
        }
        if (requireStrong) {
            throw new IllegalStateException(
                    "Refusing to start with default/insecure secrets (app.secrets.require-strong=true): "
                            + String.join("; ", issues));
        }
        log.warn("SECRETS: running with default credentials — acceptable for local dev only. "
                + "Set APP_ADMIN_USER/APP_ADMIN_PASS/WORKER_TOKEN/DB_PASS and "
                + "app.secrets.require-strong=true in production.");
    }

    static List<String> findIssues(String adminUser, String adminPass, String workerToken, String dbPass) {
        List<String> issues = new ArrayList<>();
        if (DEFAULT_ADMIN_USER.equals(adminUser) && DEFAULT_ADMIN_PASS.equals(adminPass)) {
            issues.add("admin credentials are the shipped default (APP_ADMIN_USER/APP_ADMIN_PASS)");
        }
        if (workerToken == null || workerToken.isBlank() || workerToken.contains(DEFAULT_WORKER_TOKEN)) {
            issues.add("worker token is missing or the shipped default (WORKER_TOKEN)");
        }
        if (DEFAULT_DB_PASS.equals(dbPass)) {
            issues.add("database password is the shipped default (DB_PASS)");
        }
        return issues;
    }
}
