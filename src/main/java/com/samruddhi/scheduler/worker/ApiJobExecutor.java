package com.samruddhi.scheduler.worker;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.exception.WorkerExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.util.HashSet;
import java.util.Set;

/**
 * Executes HTTP jobs. Payload JSON: {"url":"...","method":"GET","headers":{},"body":"..."}.
 * SSRF-guarded by {@link OutboundHttpPolicy} (resolution-based, not string prefixes).
 */
@Component
public class ApiJobExecutor implements JobExecutor {

    private static final Logger log = LoggerFactory.getLogger(ApiJobExecutor.class);
    private static final int MAX_OUTPUT = 65536;

    private final ObjectMapper objectMapper;
    private final OutboundHttpPolicy egressPolicy;
    private final int connectTimeoutMs;

    public ApiJobExecutor(ObjectMapper objectMapper,
                          @Value("${worker.http.allowlist:}") String allowlist,
                          @Value("${worker.http.connect-timeout-ms:3000}") int connectTimeoutMs,
                          @Value("${worker.http.allowed-ports:}") String allowedPorts) {
        this.objectMapper = objectMapper;
        this.connectTimeoutMs = Math.max(1, connectTimeoutMs);
        Set<String> hosts = new HashSet<>();
        if (allowlist != null && !allowlist.isBlank()) {
            for (String h : allowlist.split(",")) {
                if (!h.isBlank()) hosts.add(h.strip().toLowerCase(java.util.Locale.ROOT));
            }
        }
        Set<Integer> ports = new HashSet<>();
        if (allowedPorts != null && !allowedPorts.isBlank()) {
            for (String p : allowedPorts.split(",")) {
                try {
                    int port = Integer.parseInt(p.strip());
                    if (port >= 1 && port <= 65535) ports.add(port);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("Invalid worker.http.allowed-ports entry: '" + p + "'");
                }
            }
        }
        this.egressPolicy = new OutboundHttpPolicy(hosts, ports.isEmpty() ? null : ports, null);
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
                for (var entry : headers.properties()) {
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

        int timeoutSeconds = job.getTimeoutSeconds() != null ? Math.max(1, job.getTimeoutSeconds()) : 30;
        log.info("API executor calling {} {} idempotencyKey={} timeout={}s", method, url,
                context.idempotencyKey() != null ? context.idempotencyKey() : "-", timeoutSeconds);
        try {
            String finalBody = body;
            // Per-call client so the job's own timeout is honored (the shared
            // builder carries only global defaults and cannot vary per call).
            RestClient restClient = clientFor(timeoutSeconds);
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
        egressPolicy.validate(url);
    }

    private RestClient clientFor(int timeoutSeconds) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeoutMs);
        factory.setReadTimeout(timeoutSeconds * 1000);
        return RestClient.builder().requestFactory(factory).build();
    }

    private String truncate(String s) {
        return s.length() <= MAX_OUTPUT ? s : s.substring(0, MAX_OUTPUT) + "...[truncated]";
    }
}
