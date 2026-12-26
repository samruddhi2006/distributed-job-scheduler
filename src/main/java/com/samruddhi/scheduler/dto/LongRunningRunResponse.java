package com.samruddhi.scheduler.dto;

import lombok.Builder;
import lombok.Value;

@Builder
@Value
public class LongRunningRunResponse {
  long runId;
  String jobName;
  String status;
  Long workerId;
  String startedAt;
  Long elapsedDurationMs;
  long thresholdMs;
}