package com.samruddhi.scheduler.dto;

import lombok.Builder;
import lombok.Value;

@Builder
@Value
public class JobHealthSummaryResponse {
  long jobId;
  String jobName;
  long executionCount;
  long successCount;
  long failureCount;
  double successRate;
  double failureRate;
  long averageDurationMs;
  long longRunningCount;
}