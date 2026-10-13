package com.samruddhi.scheduler.client;

import com.samruddhi.scheduler.dto.WorkerJobExecutionRequest;
import com.samruddhi.scheduler.dto.WorkerJobExecutionResponse;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.exception.WorkerCommunicationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class WorkerClient {

    private static final Logger log = LoggerFactory.getLogger(WorkerClient.class);

    private final RestClient restClient;
    private final String workerToken;

    public WorkerClient(
            RestClient.Builder restClientBuilder,
            @Value("${worker.auth-token:change-me-worker-token}") String workerToken
    ) {
        this.restClient = restClientBuilder.build();
        this.workerToken = workerToken;
    }

    public WorkerJobExecutionResponse executeJob(
            Worker worker,
            WorkerJobExecutionRequest request
    ) {

        String url =
                "http://"
                        + worker.getHost()
                        + ":"
                        + worker.getPort()
                        + "/worker/executions";

        try {
            log.debug("POST {} for job {} execution {}", url, request.getJobId(), request.getExecutionId());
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
}

