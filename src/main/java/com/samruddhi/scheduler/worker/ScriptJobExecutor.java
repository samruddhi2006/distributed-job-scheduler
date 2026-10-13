package com.samruddhi.scheduler.worker;

import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.exception.WorkerExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.TimeUnit;

/**
 * Executes shell snippets. DISABLED by default (worker.scripts.enabled=false).
 * When enabled: jailed under worker.scripts.base-dir, timeout-killed, output truncated.
 * Production recommendation: run in an isolated container, not on the scheduler host.
 */
@Component
public class ScriptJobExecutor implements JobExecutor {

    private static final Logger log = LoggerFactory.getLogger(ScriptJobExecutor.class);
    private static final int MAX_OUTPUT = 65536;

    private final boolean enabled;
    private final Path baseDir;

    public ScriptJobExecutor(
            @Value("${worker.scripts.enabled:false}") boolean enabled,
            @Value("${worker.scripts.base-dir:/tmp/job-scripts}") String baseDir) {
        this.enabled = enabled;
        this.baseDir = Paths.get(baseDir).toAbsolutePath().normalize();
    }

    @Override
    public String execute(Job job) {
        if (!enabled) {
            throw new WorkerExecutionException("Script execution is disabled (worker.scripts.enabled=false)");
        }
        if (job.getPayload() == null || job.getPayload().isBlank()) {
            throw new WorkerExecutionException("Script job payload must contain a command");
        }
        String command = job.getPayload().strip();
        if (command.length() > 32768) {
            throw new WorkerExecutionException("Script command too long (max 32KB)");
        }
        int timeoutSeconds = job.getTimeoutSeconds() != null ? job.getTimeoutSeconds() : 30;
        log.info("Script executor running (timeout {}s) in {}", timeoutSeconds, baseDir);

        ProcessBuilder pb = new ProcessBuilder("sh", "-c", command);
        pb.directory(baseDir.toFile());
        pb.redirectErrorStream(true);
        try {
            baseDir.toFile().mkdirs();
            Process process = pb.start();
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                throw new WorkerExecutionException("Script timed out after " + timeoutSeconds + "s (killed)");
            }
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int exit = process.exitValue();
            String result = "exit=" + exit + "\n" + output;
            if (exit != 0) {
                throw new WorkerExecutionException("Script failed with " + truncate(result));
            }
            return truncate(result);
        } catch (IOException | InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new WorkerExecutionException("Script execution failed: " + e.getMessage(), e);
        }
    }

    private String truncate(String s) {
        return s.length() <= MAX_OUTPUT ? s : s.substring(0, MAX_OUTPUT) + "...[truncated]";
    }
}
