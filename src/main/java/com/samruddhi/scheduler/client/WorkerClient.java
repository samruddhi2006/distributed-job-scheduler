package com.samruddhi.scheduler.client;

import com.samruddhi.scheduler.dto.WorkerJobExecutionRequest;
import com.samruddhi.scheduler.dto.WorkerJobExecutionResponse;
import com.samruddhi.scheduler.entity.Worker;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class WorkerClient {

    private final RestClient restClient;

    public WorkerClient(
            RestClient.Builder restClientBuilder
    ) {
        this.restClient = restClientBuilder.build();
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

        return restClient
                .post()
                .uri(url)
                .body(request)
                .retrieve()
                .body(WorkerJobExecutionResponse.class);
    }
}

