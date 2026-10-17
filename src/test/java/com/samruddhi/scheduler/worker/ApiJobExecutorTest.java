package com.samruddhi.scheduler.worker;

import tools.jackson.databind.json.JsonMapper;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.exception.WorkerExecutionException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class ApiJobExecutorTest {

    private ApiJobExecutor executor(String allowlist) {
        return new ApiJobExecutor(JsonMapper.builder().build(), allowlist, 3000, "");
    }

    private Job job(String payload) {
        return Job.builder().name("api").type(JobType.API).payload(payload).timeoutSeconds(5).build();
    }

    @Test
    void rejectsMissingUrl() {
        ApiJobExecutor ex = executor("");
        assertThrows(WorkerExecutionException.class, () -> ex.execute(job("{}")));
        assertThrows(WorkerExecutionException.class, () -> ex.execute(job(null)));
    }

    @Test
    void blocksMetadataAddress() {
        ApiJobExecutor ex = executor("");
        assertThrows(WorkerExecutionException.class,
                () -> ex.execute(job("{\"url\":\"http://169.254.169.254/latest\"}")));
    }

    @Test
    void blocksInternalWhenNotAllowlisted() {
        ApiJobExecutor ex = executor("");
        assertThrows(WorkerExecutionException.class,
                () -> ex.execute(job("{\"url\":\"http://localhost:8080/x\"}")));
    }

    @Test
    void enforcesAllowlist() {
        ApiJobExecutor ex = executor("api.example.com");
        // Must not throw on validation path; call fails at network but with API-call wrapper,
        // not allowlist rejection. Use validateUrl directly for determinism.
        assertThrows(WorkerExecutionException.class, () -> ex.validateUrl("http://evil.example.com/x"));
        assertDoesNotThrow(() -> ex.validateUrl("https://api.example.com/x"));
    }

    @Test
    void rejectsNonHttpScheme() {
        ApiJobExecutor ex = executor("");
        assertThrows(WorkerExecutionException.class, () -> ex.validateUrl("ftp://example.com/x"));
    }

    @Test
    void honorsPerJobReadTimeout() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/slow", exchange -> {
            try {
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] body = "too-late".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.setExecutor(Executors.newSingleThreadExecutor());
        server.start();
        try {
            String url = "http://localhost:" + server.getAddress().getPort() + "/slow";
            Job job = Job.builder().name("api").type(JobType.API)
                    .payload("{\"url\":\"" + url + "\"}").timeoutSeconds(1).build();
            WorkerExecutionException e = assertThrows(WorkerExecutionException.class,
                    () -> executor("localhost").execute(job));
            assertTrue(e.getMessage().startsWith("API call failed"), e.getMessage());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void fastEndpointSucceedsWithinTimeout() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ok", exchange -> {
            byte[] body = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.setExecutor(Executors.newSingleThreadExecutor());
        server.start();
        try {
            String url = "http://localhost:" + server.getAddress().getPort() + "/ok";
            Job job = Job.builder().name("api").type(JobType.API)
                    .payload("{\"url\":\"" + url + "\"}").timeoutSeconds(10).build();
            assertTrue(executor("localhost").execute(job).contains("UP"));
        } finally {
            server.stop(0);
        }
    }
}
