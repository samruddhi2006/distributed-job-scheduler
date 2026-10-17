package com.samruddhi.scheduler.worker;

import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.exception.WorkerExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * Executes read-only SQL. Only SELECT/WITH/EXPLAIN allowed.
 * Uses the app DataSource (ideally a read-only role in production).
 * Write access must be an explicit, separately authorized capability (not this executor).
 */
@Component
public class DatabaseJobExecutor implements JobExecutor {

    private static final Logger log = LoggerFactory.getLogger(DatabaseJobExecutor.class);
    private static final int MAX_OUTPUT = 65536;
    private static final int MAX_ROWS = 1000;

    private final JdbcTemplate jdbcTemplate;

    public DatabaseJobExecutor(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public String execute(Job job) {
        if (job.getPayload() == null || job.getPayload().isBlank()) {
            throw new WorkerExecutionException("Database job payload must contain SQL");
        }
        String sql = job.getPayload().strip();
        validateReadOnly(sql);
        int timeoutSeconds = job.getTimeoutSeconds() != null ? job.getTimeoutSeconds() : 30;
        log.info("Database executor running read-only query (timeout {}s)", timeoutSeconds);
        try {
            // Per-execution template: JdbcTemplate.setQueryTimeout mutates the
            // shared singleton, so concurrent jobs would race each other's
            // timeouts. A fresh template per call isolates the setting.
            JdbcTemplate isolated = new JdbcTemplate(jdbcTemplate.getDataSource());
            isolated.setQueryTimeout(timeoutSeconds);
            List<java.util.Map<String, Object>> rows = isolated.queryForList(limitRows(sql));
            StringBuilder sb = new StringBuilder("rows=").append(rows.size()).append("\n");
            for (var row : rows) {
                sb.append(row).append("\n");
                if (sb.length() > MAX_OUTPUT) break;
            }
            return truncate(sb.toString());
        } catch (WorkerExecutionException e) {
            throw e;
        } catch (Exception e) {
            throw new WorkerExecutionException("Query failed: " + e.getMessage(), e);
        }
    }

    void validateReadOnly(String sql) {
        String normalized = sql.strip().toUpperCase(Locale.ROOT);
        // Single statement only: stacked queries (including data-modifying
        // CTEs smuggled behind a WITH prefix) are the classic blacklist
        // bypass, so reject statement separators outright.
        String body = normalized.endsWith(";")
                ? normalized.substring(0, normalized.length() - 1) : normalized;
        if (body.contains(";")) {
            throw new WorkerExecutionException("Multi-statement SQL is not allowed");
        }
        // Strip leading comments/parens for the check.
        String head = body.replaceAll("^(\\s|\\([^)]*\\)|/\\*.*?\\*/|--[^\\n]*\\n)+", "");
        boolean allowed = head.startsWith("SELECT") || head.startsWith("WITH") || head.startsWith("EXPLAIN");
        if (!allowed) {
            throw new WorkerExecutionException("Only read-only SELECT/WITH/EXPLAIN queries allowed");
        }
        // Defense-in-depth (string check only — the real control is a
        // read-only DB role): reject data-modifying keywords ANYWHERE,
        // including inside WITH bodies where PostgreSQL allows
        // data-modifying CTEs (WITH x AS (DELETE ...) SELECT). This
        // over-blocks exotic but legitimate queries containing those words;
        // that is the safe direction for a keyword filter.
        for (String keyword : List.of("INSERT", "UPDATE", "DELETE", "DROP", "ALTER", "TRUNCATE",
                "GRANT", "REVOKE", "COPY", "CALL", "MERGE", "VACUUM", "FOR UPDATE")) {
            if (body.matches("(?s).*\\b" + keyword + "\\b.*")) {
                throw new WorkerExecutionException("Disallowed keyword in read-only query: " + keyword);
            }
        }
    }

    private String limitRows(String sql) {
        if (sql.toUpperCase(Locale.ROOT).matches("(?s).*\\bLIMIT\\b.*")) return sql;
        String trimmed = sql.strip();
        boolean trailingSemi = trimmed.endsWith(";");
        String core = trailingSemi ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        return core + " LIMIT " + MAX_ROWS + (trailingSemi ? ";" : "");
    }

    private String truncate(String s) {
        return s.length() <= MAX_OUTPUT ? s : s.substring(0, MAX_OUTPUT) + "...[truncated]";
    }
}
