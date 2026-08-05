package com.samruddhi.scheduler.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class CreateWorkerRequest {

    @NotBlank
    private String workerName;

    @NotBlank
    private String host;

    @NotNull
    private Integer port;
}