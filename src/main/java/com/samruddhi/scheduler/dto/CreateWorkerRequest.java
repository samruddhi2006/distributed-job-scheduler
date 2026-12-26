package com.samruddhi.scheduler.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class CreateWorkerRequest {

    @NotBlank
    @Size(max = 255)
    private String workerName;

    @NotBlank
    @Size(max = 255)
    private String host;

    @NotNull
    @Min(1)
    @Max(65535)
    private Integer port;

    /** Comma-separated executor types (API,SCRIPT,DATABASE); null/blank = all. */
    @Size(max = 512)
    private String capabilities;

    @Size(max = 64)
    private String softwareVersion;

    /** Max concurrent RUNNING runs; null or 0 = unlimited. */
    @Min(0)
    private Integer maxConcurrency;
}