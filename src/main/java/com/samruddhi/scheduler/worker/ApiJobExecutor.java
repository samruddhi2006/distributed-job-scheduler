package com.samruddhi.scheduler.worker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.exception.WorkerExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.util.HashSet;
import java.util.Set;

/**
 * Executes HTTP jobs. Payload JSON: {"url":"...","method":"GET","headers":{},"body":"..."}.
 * SSRF-guarded: allowlist + private/metadata range blocking.
 */
@Component
public class ApiJobExecutor implements JobExecutor {

    private static final Logger log = LoggerFactory.getLogger(ApiJobExecutor.class);
    private static final int MAX_OUTPUT = 65536;

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final Set<String> allowlistHosts;

    public ApiJobExecutor(RestClient.Builder restClientBuilder,
                          ObjectMapper objectMapper,
                          @Value("${worker.http.allowlist:}") String allowlist) {
        this.restClient = restClientBuilder.build();
        this.objectMapper = objectMapper;
        this.allowlistHosts = new HashSet<>();
        if (allowlist != null && !allowlist.isBlank()) {
            for (String h : allowlist.split(",")) {
                if (!h.isBlank()) allowlistHosts.add(h.strip().toLowerCase());
            }
        }
    }

    @Override
    public String execute(Job job) {
        return execute(job, ExecutionContext.empty());
    }

    /**
     * Correction 5: propagates the scheduler-issued idempotency key downstream
     * as an {@code Idempotency-Key} header so supporting HTTP APIs can dedupe
     * retries. This is best-effort: only endpoints that honor the header gain
     * protection. It does NOT fence the external call itself — a lease checked
     * before this call may still expire mid-call; downstream enforcement (or
     * reconciler + append-only history) remains the safety net.
     */
    @Override
    public String execute(Job job, ExecutionContext context) {
        if (job.getPayload() == null || job.getPayload().isBlank()) {
            throw new WorkerExecutionException("API job payload must contain url");
        }
        String url;
        String method = "GET";
        String body = null;
        java.util.Map<String, String> extraHeaders = new java.util.LinkedHashMap<>();
        try {
            JsonNode node = objectMapper.readTree(job.getPayload());
            url = node.path("url").asText(null);
            if (node.has("method") && !node.path("method").asText().isBlank()) {
                method = node.path("method").asText("GET").toUpperCase();
            }
            if (node.has("body") && !node.path("body").isNull()) {
                body = node.path("body").isTextual() ? node.path("body").asText() : node.path("body").toString();
            }
            JsonNode headers = node.path("headers");
            if (headers.isObject()) {
                var fields = headers.fields();
                while (fields.hasNext()) {
                    var entry = fields.next();
                    String name = entry.getKey().strip();
                    // Never allow payload headers to override security/identity headers.
                    if (name.equalsIgnoreCase("idempotency-key") || name.equalsIgnoreCase("x-worker-token")
                            || name.equalsIgnoreCase("authorization") || name.isBlank()) continue;
                    extraHeaders.put(name, entry.getValue().asText(""));
                }
            }
        } catch (WorkerExecutionException e) {
            throw e;
        } catch (Exception e) {
            throw new WorkerExecutionException("Invalid API payload JSON: " + e.getMessage(), e);
        }
        if (url == null || url.isBlank()) {
            throw new WorkerExecutionException("API job payload must contain url");
        }
        validateUrl(url);

        int timeoutSeconds = job.getTimeoutSeconds() != null ? job.getTimeoutSeconds() : 30;
        log.info("API executor calling {} {} idempotencyKey={}", method, url,
                context.idempotencyKey() != null ? context.idempotencyKey() : "-");
        try {
            String finalBody = body;
            var spec = restClient.method(HttpMethod.valueOf(method))
                    .uri(URI.create(url))
                    .header("Content-Type", "application/json");
            for (var header : extraHeaders.entrySet()) {
                spec = spec.header(header.getKey(), header.getValue());
            }
            if (context.idempotencyKey() != null && !context.idempotencyKey().isBlank()) {
                spec = spec.header("Idempotency-Key", context.idempotencyKey());
            }
            String response = spec
                    .body(finalBody != null ? finalBody : "")
                    .retrieve()
                    .body(String.class);
            return truncate(response == null ? "" : response);
        } catch (IllegalArgumentException e) {
            throw new WorkerExecutionException("Unsupported HTTP method: " + method);
        } catch (Exception e) {
            throw new WorkerExecutionException("API call failed: " + e.getMessage(), e);
        }
    }

    void validateUrl(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (Exception e) {
            throw new WorkerExecutionException("Invalid URL: " + url);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new WorkerExecutionException("Only http/https URLs allowed: " + url);
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
        if (host.isBlank()) {
            throw new WorkerExecutionException("URL must have a host: " + url);
        }
        // Block cloud metadata + loopback unless explicitly allowlisted.
        if (host.equals("169.254.169.254") || host.equals("metadata.google.internal")) {
            throw new WorkerExecutionException("Blocked metadata address: " + host);
        }
        if (isPrivateOrLoopback(host) && !allowlistHosts.contains(host)) {
            throw new WorkerExecutionException("Blocked internal address (not allowlisted): " + host);
        }
        if (!allowlistHosts.isEmpty() && !allowlistHosts.contains(host)) {
            throw new WorkerExecutionException("Host not in allowlist: " + host);
        }
    }

    private boolean isPrivateOrLoopback(String host) {
        return host.equals("localhost") || host.equals("127.0.0.1") || host.equals("::1")
                || host.startsWith("10.") || host.startsWith("192.168.")
                || host.startsWith("172.16.") || host.startsWith("172.17.")
                || host.startsWith("172.18.") || host.startsWith("172.19.")
                || host.startsWith("172.2") || host.startsWith("172.30.") || host.startsWith("172.31.")
                || host.endsWith(".local") || host.endsWith(".internal");
    }

    private String truncate(String s) {
        return s.length() <= MAX_OUTPUT ? s : s.substring(0, MAX_OUTPUT) + "...[truncated]";
    }
}
