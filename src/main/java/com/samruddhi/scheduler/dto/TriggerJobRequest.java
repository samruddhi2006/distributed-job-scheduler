package com.samruddhi.scheduler.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class TriggerJobRequest {

    /** Per-run payload override (null = use the job's configured payload). */
    @Size(max = 262144, message = "payload must be <= 256KB")
    private String payloadOverride;
}
