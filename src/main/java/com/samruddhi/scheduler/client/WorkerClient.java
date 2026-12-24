package com.samruddhi.scheduler.client;

import com.samruddhi.scheduler.dto.WorkerJobExecutionRequest;
import com.samruddhi.scheduler.dto.WorkerJobExecutionResponse;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.exception.WorkerCommunicationException;
import com.samruddhi.scheduler.repository.JobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class WorkerClient {

    private static final Logger log = LoggerFactory.getLogger(WorkerClient.class);
    /** Dispatch margin above the job's own timeout: worker-side overhead + ack. */
    static final int DISPATCH_MARGIN_SECONDS = 30;
    /** Floor so tiny timeouts still allow HTTP handshake + scheduling jitter. */
    static final int MIN_READ_TIMEOUT_SECONDS = 60;

    private final RestClient.Builder restClientBuilder;
    private final JobRepository jobRepository;
    private final String workerToken;
    private final int connectTimeoutMs;
    private final String scheme;

    public WorkerClient(
            RestClient.Builder restClientBuilder,
            JobRepository jobRepository,
            @Value("${worker.auth-token:change-me-worker-token}") String workerToken,
            @Value("${worker.http.connect-timeout-ms:3000}") int connectTimeoutMs,
            @Value("${worker.http.scheme:http}") String scheme
    ) {
        this.restClientBuilder = restClientBuilder;
        this.jobRepository = jobRepository;
        this.workerToken = workerToken;
        this.connectTimeoutMs = connectTimeoutMs;
        String normalized = scheme == null ? "http" : scheme.strip().toLowerCase();
        if (!normalized.equals("http") && !normalized.equals("https")) {
            throw new IllegalArgumentException(
                    "Unsupported worker.http.scheme '" + scheme + "' (supported: http, https)");
        }
        this.scheme = normalized;
    }

    public WorkerJobExecutionResponse executeJob(
            Worker worker,
            WorkerJobExecutionRequest request
    ) {

        // Scheme is explicit configuration, never hardcoded: plaintext HTTP
        // is acceptable only for isolated local/dev networks; production must
        // set worker.http.scheme=https (or terminate TLS at a reverse proxy
        // and keep cluster-internal HTTP documented as the threat boundary).
        String url =
                scheme
                        + "://"
                        + worker.getHost()
                        + ":"
                        + worker.getPort()
                        + "/worker/executions";

        // The worker may legitimately take up to the job's own timeout, so the
        // dispatch call must wait longer than that (plus margin) instead of
        // using a fixed short read timeout — otherwise every long execution
        // looks like a transport failure and the run is wrongly requeued.
        int readTimeoutSeconds = readTimeoutForJob(request.getJobId());
        RestClient restClient = clientFor(readTimeoutSeconds);
        try {
            log.debug("POST {} for job {} execution {} (readTimeout={}s)", url,
                    request.getJobId(), request.getExecutionId(), readTimeoutSeconds);
            return restClient
                    .post()
                    .uri(url)
                    .header("X-Worker-Token", workerToken)
                    .body(request)
                    .retrieve()
                    .body(WorkerJobExecutionResponse.class);
        } catch (RestClientException ex) {
            log.error("Worker {} ({}:{}) unreachable: {}", worker.getWorkerName(), worker.getHost(), worker.getPort(), ex.getMessage());
            throw new WorkerCommunicationException(
                    "Worker " + worker.getWorkerName() + " unreachable: " + ex.getMessage(), ex);
        }
    }

    private RestClient clientFor(int readTimeoutSeconds) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeoutMs);
        factory.setReadTimeout(readTimeoutSeconds * 1000);
        // The shared builder is not thread-safe to mutate; dispatches are
        // single-threaded today, but guard anyway for future concurrency.
        synchronized (restClientBuilder) {
            return restClientBuilder.requestFactory(factory).build();
        }
    }

    static int readTimeoutFor(Integer jobTimeoutSeconds) {
        int jobTimeout = jobTimeoutSeconds == null || jobTimeoutSeconds < 1 ? 30 : jobTimeoutSeconds;
        return Math.max(MIN_READ_TIMEOUT_SECONDS, jobTimeout + DISPATCH_MARGIN_SECONDS);
    }

    int readTimeoutForJob(Long jobId) {
        return readTimeoutFor(jobRepository.findById(jobId).map(Job::getTimeoutSeconds).orElse(null));
    }
}

