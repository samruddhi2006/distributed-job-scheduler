package com.samruddhi.scheduler.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Optional manual retry controls. {@code overrideExhausted} is honored only for
 * ADMIN principals and extends the attempt budget by one while preserving the
 * run's attempt history. {@code reason} is sanitized and audited.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RetryRunRequest {
    private Boolean overrideExhausted;
    private String reason;
}
